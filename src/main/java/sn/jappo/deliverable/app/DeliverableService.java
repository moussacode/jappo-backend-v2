package sn.jappo.deliverable.app;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.app.CohortPolicy;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortStepRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.deliverable.domain.Deliverable;
import sn.jappo.deliverable.domain.DeliverableComment;
import sn.jappo.deliverable.domain.DeliverableRepositories.CommentRepository;
import sn.jappo.deliverable.domain.DeliverableRepositories.DeliverableRepository;
import sn.jappo.deliverable.domain.DeliverableRepositories.VersionRepository;
import sn.jappo.deliverable.domain.DeliverableVersion;
import sn.jappo.document.domain.DocumentTemplate;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.program.domain.Activity;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Livrables (docs/produit.md, § 5.3, 5.4 et 6.7). Un livrable se désigne par sa participation et
 * son activité ; il existe avant même le premier enregistrement (« À rendre »).
 *
 * Droits : les porteurs du projet rendent et gèrent leur brouillon ; l'admin et les coachs de la
 * cohorte relisent (correction, validation, réouverture) ; tous commentent. Toute autre personne
 * reçoit 404, comme si le livrable n'existait pas.
 */
@Service
public class DeliverableService {

    public static final int MAX_TEXT = 100_000;
    public static final int MAX_BLOCK = 10_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Ce que la personne peut faire sur ce livrable, maintenant. */
    public record Rights(boolean canSubmit, boolean canEditDraft, boolean canReview, boolean canReopen, boolean canComment) {
    }

    /** Le contexte d'un livrable : participation, cohorte, projet, activité, et rôle de la personne. */
    public record Context(Enrollment enrollment, Cohort cohort, Project project, CohortActivity activity, CohortStep step,
                          boolean holder, boolean reviewer) {
    }

    public record View(Context context, Deliverable deliverable, DeliverableStatus status, LocalDate dueDate, boolean correctionDue,
                       boolean late, List<DeliverableVersion> versions, Map<UUID, StoredFile> files, DeliverableVersion draft,
                       DocumentTemplate template, Rights rights) {
    }

    /** Contenu proposé : selon le format, un seul de ces champs compte. */
    public record Content(UUID fileId, String url, String text, Map<String, String> document) {
    }

    /** Livrable rendu en attente de retour, pour la file « À relire » d'une cohorte. */
    public record Review(Enrollment enrollment, Project project, CohortActivity activity, DeliverableVersion version) {
    }

    private final DeliverableRepository deliverables;
    private final VersionRepository versions;
    private final CommentRepository comments;
    private final EnrollmentRepository enrollments;
    private final CohortRepository cohorts;
    private final CohortActivityRepository cohortActivities;
    private final CohortStepRepository cohortSteps;
    private final ProjectRepository projects;
    private final DocumentTemplate.Repository templates;
    private final CohortPolicy policy;
    private final CohortService cohortService;
    private final FileService files;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public DeliverableService(DeliverableRepository deliverables, VersionRepository versions, CommentRepository comments,
                              EnrollmentRepository enrollments, CohortRepository cohorts, CohortActivityRepository cohortActivities,
                              CohortStepRepository cohortSteps, ProjectRepository projects, DocumentTemplate.Repository templates,
                              CohortPolicy policy, CohortService cohortService, FileService files, ApplicationEventPublisher events,
                              Clock clock) {
        this.deliverables = deliverables;
        this.versions = versions;
        this.comments = comments;
        this.enrollments = enrollments;
        this.cohorts = cohorts;
        this.cohortActivities = cohortActivities;
        this.cohortSteps = cohortSteps;
        this.projects = projects;
        this.templates = templates;
        this.policy = policy;
        this.cohortService = cohortService;
        this.files = files;
        this.events = events;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ lecture

    /** Un retour de l'équipe sur un livrable du projet (accueil de l'entrepreneur). */
    public record Feedback(UUID activityId, String activityTitle, DeliverableComment.Kind kind, String body, UUID authorMemberId,
                           java.time.Instant at) {
    }

    /**
     * Les derniers retours de l'équipe sur les livrables d'une participation, du plus récent au plus
     * ancien : corrections demandées, validations, réouvertures, commentaires. Pas ceux des porteurs.
     * Porteurs du projet, coachs de la cohorte et admin ; sinon 404.
     */
    @Transactional(readOnly = true)
    public List<Feedback> recentFeedback(CurrentMember current, UUID enrollmentId, int limit) {
        Enrollment enrollment = enrollments.findById(enrollmentId).orElseThrow(ApiException::notFound);
        Project project = projects.findById(enrollment.getProjectId()).orElseThrow(ApiException::notFound);
        Cohort cohort = cohorts.findById(enrollment.getCohortId()).orElseThrow(ApiException::notFound);
        if (!project.isHeldBy(current.memberId()) && !policy.canSee(current, cohort)) throw ApiException.notFound();
        Map<UUID, Deliverable> byId = deliverables.findAllByEnrollmentIdIn(List.of(enrollmentId)).stream()
                .collect(java.util.stream.Collectors.toMap(Deliverable::getId, d -> d));
        if (byId.isEmpty()) return List.of();
        Map<UUID, CohortActivity> activities = cohortActivities.findAllById(byId.values().stream().map(Deliverable::getCohortActivityId).toList())
                .stream().collect(java.util.stream.Collectors.toMap(CohortActivity::getId, a -> a));
        return comments.findAllByDeliverableIdInAndKindIn(byId.keySet(), java.util.EnumSet.allOf(DeliverableComment.Kind.class)).stream()
                .filter(c -> c.getDeletedAt() == null && !project.holderIds().contains(c.getAuthorMemberId()))
                .sorted(java.util.Comparator.comparing(DeliverableComment::getCreatedAt).reversed())
                .limit(limit)
                .map(c -> {
                    CohortActivity a = activities.get(byId.get(c.getDeliverableId()).getCohortActivityId());
                    return new Feedback(a == null ? null : a.getId(), a == null ? "Livrable" : a.getTitle(), c.getKind(), c.getBody(),
                            c.getAuthorMemberId(), c.getCreatedAt());
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public View get(CurrentMember current, UUID enrollmentId, UUID activityId) {
        return view(context(current, enrollmentId, activityId));
    }

    @Transactional(readOnly = true)
    public DeliverableVersion version(CurrentMember current, UUID enrollmentId, UUID activityId, int number) {
        Context c = context(current, enrollmentId, activityId);
        Deliverable d = deliverables.findByEnrollmentIdAndCohortActivityId(enrollmentId, c.activity().getId()).orElseThrow(ApiException::notFound);
        return versions.findByDeliverableIdAndNumber(d.getId(), number).orElseThrow(ApiException::notFound);
    }

    @Transactional(readOnly = true)
    public FileService.Download file(CurrentMember current, UUID enrollmentId, UUID activityId, int number) {
        DeliverableVersion v = version(current, enrollmentId, activityId, number);
        if (v.getFileId() == null) throw ApiException.notFound();
        return files.open(files.get(v.getFileId()));
    }

    /** Métadonnées du fichier d'une version (null si ce n'est pas un fichier). */
    @Transactional(readOnly = true)
    public StoredFile fileOf(DeliverableVersion version) {
        return version.getFileId() == null ? null : files.get(version.getFileId());
    }

    /** Fil du livrable, du plus ancien au plus récent. */
    @Transactional(readOnly = true)
    public List<DeliverableComment> comments(CurrentMember current, UUID enrollmentId, UUID activityId) {
        Context c = context(current, enrollmentId, activityId);
        return deliverables.findByEnrollmentIdAndCohortActivityId(enrollmentId, c.activity().getId())
                .map(d -> comments.findAllByDeliverableIdOrderByCreatedAt(d.getId())).orElse(List.of());
    }

    /** Numéro de chaque version citée par le fil. */
    @Transactional(readOnly = true)
    public Map<UUID, Integer> versionNumbers(List<DeliverableComment> thread) {
        Set<UUID> ids = new HashSet<>();
        thread.forEach(c -> { if (c.getVersionId() != null) ids.add(c.getVersionId()); });
        Map<UUID, Integer> result = new LinkedHashMap<>();
        versions.findAllById(ids).forEach(v -> result.put(v.getId(), v.getNumber()));
        return result;
    }

    /** Livrables rendus qui attendent un retour dans une cohorte, du plus ancien au plus récent. */
    @Transactional(readOnly = true)
    public List<Review> reviews(CurrentMember current, UUID cohortId) {
        Cohort cohort = cohorts.findById(cohortId).orElseThrow(ApiException::notFound);
        policy.checkCanSee(current, cohort);
        List<Deliverable> waiting = deliverables.findAllByCohortIdAndStatus(cohortId, DeliverableStatus.SUBMITTED);
        if (waiting.isEmpty()) return List.of();
        Map<UUID, Enrollment> byEnrollment = new LinkedHashMap<>();
        enrollments.findAllById(waiting.stream().map(Deliverable::getEnrollmentId).toList()).forEach(e -> byEnrollment.put(e.getId(), e));
        Map<UUID, Project> byProject = new LinkedHashMap<>();
        projects.findAllById(byEnrollment.values().stream().map(Enrollment::getProjectId).toList()).forEach(p -> byProject.put(p.getId(), p));
        Map<UUID, CohortActivity> byActivity = new LinkedHashMap<>();
        cohortActivities.findAllById(waiting.stream().map(Deliverable::getCohortActivityId).toList()).forEach(a -> byActivity.put(a.getId(), a));
        Map<UUID, DeliverableVersion> latest = new LinkedHashMap<>();
        versions.findAllByDeliverableIdInAndNumberIsNotNull(waiting.stream().map(Deliverable::getId).toList())
                .forEach(v -> latest.merge(v.getDeliverableId(), v, (a, b) -> a.getNumber() > b.getNumber() ? a : b));
        return waiting.stream()
                .filter(d -> byEnrollment.get(d.getEnrollmentId()) != null && byEnrollment.get(d.getEnrollmentId()).isActive()
                        && byActivity.get(d.getCohortActivityId()) != null && byActivity.get(d.getCohortActivityId()).isLive()
                        && latest.containsKey(d.getId()))
                .map(d -> {
                    Enrollment e = byEnrollment.get(d.getEnrollmentId());
                    return new Review(e, byProject.get(e.getProjectId()), byActivity.get(d.getCohortActivityId()), latest.get(d.getId()));
                })
                .sorted(Comparator.comparing(r -> r.version().getSubmittedAt()))
                .toList();
    }

    // ------------------------------------------------------------------ brouillon (porteur)

    @Transactional
    public View saveDraft(CurrentMember current, UUID enrollmentId, UUID activityId, Content content) {
        Context c = context(current, enrollmentId, activityId);
        Activity.DeliverableFormat format = c.activity().getDeliverableFormat();
        requireHolderCanSubmit(c);
        if (format != Activity.DeliverableFormat.TEXT && format != Activity.DeliverableFormat.DOCUMENT) {
            throw ApiException.conflict("INVALID_TRANSITION", "Un fichier ou un lien se rend directement, sans brouillon.");
        }
        Deliverable d = findOrCreate(c);
        DeliverableVersion draft = versions.findByDeliverableIdAndNumberIsNull(d.getId()).orElse(null);
        if (format == Activity.DeliverableFormat.TEXT) {
            String text = cleanText(content.text(), false);
            if (draft == null) draft = DeliverableVersion.text(d.getId(), text);
            else draft.updateDraft(text, null, null);
        } else {
            DocumentTemplate template = template(c.activity());
            String data = documentData(template, content.document(), false);
            if (draft == null) draft = DeliverableVersion.document(d.getId(), template.getId(), template.getDefinitionVersion(), data);
            else draft.updateDraft(null, template.getDefinitionVersion(), data);
        }
        versions.saveAndFlush(draft);
        return view(c);
    }

    @Transactional
    public View deleteDraft(CurrentMember current, UUID enrollmentId, UUID activityId) {
        Context c = context(current, enrollmentId, activityId);
        if (!c.holder()) throw ApiException.forbidden("Seuls les porteurs du projet gèrent le brouillon.");
        deliverables.findByEnrollmentIdAndCohortActivityId(enrollmentId, c.activity().getId())
                .flatMap(d -> versions.findByDeliverableIdAndNumberIsNull(d.getId()))
                .ifPresent(versions::delete);
        versions.flush();
        return view(c);
    }

    // ------------------------------------------------------------------ rendre (porteur)

    /**
     * Rendre : crée la version suivante, figée, et passe le livrable à « Rendu ». Le contenu vient
     * de la requête ; pour un texte ou un document, à défaut, du brouillon. Le brouillon disparaît.
     */
    @Transactional
    public View submit(CurrentMember current, UUID enrollmentId, UUID activityId, Content content, String submissionKey) {
        Context c = context(current, enrollmentId, activityId);
        String key = submissionKey == null || submissionKey.isBlank() ? null : submissionKey.strip();
        if (key != null && key.length() > 64) throw ApiException.invalid("Idempotency-Key", "SIZE", "Clé d'envoi trop longue.");
        // Même clé déjà reçue (nouvel essai après une coupure) : le rendu a eu lieu, on le renvoie
        if (key != null) {
            Deliverable known = deliverables.findByEnrollmentIdAndCohortActivityId(c.enrollment().getId(), c.activity().getId()).orElse(null);
            if (known != null && versions.findByDeliverableIdAndSubmissionKey(known.getId(), key).isPresent()) return view(c);
        }
        requireHolderCanSubmit(c);
        Deliverable d = findOrCreate(c);
        d.submitted();
        DeliverableVersion draft = versions.findByDeliverableIdAndNumberIsNull(d.getId()).orElse(null);
        DeliverableVersion version = switch (c.activity().getDeliverableFormat()) {
            case FILE -> {
                if (content.fileId() == null) throw ApiException.invalid("fileId", "NOT_NULL", "Joignez un fichier.");
                yield DeliverableVersion.file(d.getId(), files.claim(current, content.fileId()).getId());
            }
            case LINK -> DeliverableVersion.link(d.getId(), cleanUrl(content.url()));
            case TEXT -> {
                String text = content.text() != null ? content.text() : draft == null ? null : draft.getTextBody();
                yield DeliverableVersion.text(d.getId(), cleanText(text, true));
            }
            case DOCUMENT -> {
                DocumentTemplate template = template(c.activity());
                Map<String, String> data = content.document() != null ? content.document() : draft == null ? null : readDocument(draft.getDocumentData());
                yield DeliverableVersion.document(d.getId(), template.getId(), template.getDefinitionVersion(), documentData(template, data, true));
            }
        };
        if (draft != null) {
            versions.delete(draft);
            versions.flush();
        }
        int number = versions.lastNumber(d.getId()) + 1;
        version.submit(number, clock.instant(), current.memberId(), key);
        versions.save(version);
        deliverables.flush();
        versions.flush();
        publish(DeliverableEvent.Kind.SUBMITTED, c, d, current, number, null, null);
        return view(c);
    }

    // ------------------------------------------------------------------ relecture (coach, admin)

    @Transactional
    public View requestChanges(CurrentMember current, UUID enrollmentId, UUID activityId, String body, LocalDate correctionDueDate) {
        Context c = requireReviewer(current, enrollmentId, activityId);
        if (correctionDueDate != null && correctionDueDate.isBefore(cohortService.today())) {
            throw ApiException.invalid("correctionDueDate", "FUTURE_OR_PRESENT", "L'échéance de correction ne peut pas être passée.");
        }
        Deliverable d = existing(c);
        d.changesRequested();
        String text = required(body, "Expliquez ce qu'il faut corriger.");
        decide(c, d, current, DeliverableComment.Kind.CHANGES_REQUESTED, text, correctionDueDate);
        publish(DeliverableEvent.Kind.CHANGES_REQUESTED, c, d, current, versions.lastNumber(d.getId()), text, correctionDueDate);
        return view(c);
    }

    @Transactional
    public View approve(CurrentMember current, UUID enrollmentId, UUID activityId, String body) {
        Context c = requireReviewer(current, enrollmentId, activityId);
        Deliverable d = existing(c);
        d.approved();
        String text = body == null || body.isBlank() ? null : body.strip();
        decide(c, d, current, DeliverableComment.Kind.APPROVED, text, null);
        publish(DeliverableEvent.Kind.APPROVED, c, d, current, versions.lastNumber(d.getId()), text, null);
        return view(c);
    }

    @Transactional
    public View reopen(CurrentMember current, UUID enrollmentId, UUID activityId, String body) {
        Context c = requireReviewer(current, enrollmentId, activityId);
        Deliverable d = existing(c);
        d.reopened();
        String text = required(body, "Expliquez pourquoi vous rouvrez ce livrable.");
        decide(c, d, current, DeliverableComment.Kind.REOPENED, text, null);
        publish(DeliverableEvent.Kind.REOPENED, c, d, current, versions.lastNumber(d.getId()), text, null);
        return view(c);
    }

    // ------------------------------------------------------------------ fil de commentaires

    @Transactional
    public DeliverableComment comment(CurrentMember current, UUID enrollmentId, UUID activityId, String body, Integer versionNumber) {
        Context c = context(current, enrollmentId, activityId);
        Deliverable d = findOrCreate(c);
        UUID versionId = versionNumber == null ? null : versions.findByDeliverableIdAndNumber(d.getId(), versionNumber)
                .map(DeliverableVersion::getId)
                .orElseThrow(() -> ApiException.invalid("versionNumber", "NOT_FOUND", "Cette version n'existe pas."));
        DeliverableComment comment = new DeliverableComment(d.getId(), current.memberId(), DeliverableComment.Kind.COMMENT,
                required(body, "Écrivez un message."), versionId, null);
        DeliverableComment saved = comments.saveAndFlush(comment);
        publish(DeliverableEvent.Kind.COMMENTED, c, d, current, versionNumber, saved.getBody(), null);
        return saved;
    }

    @Transactional
    public DeliverableComment editComment(CurrentMember current, UUID enrollmentId, UUID activityId, UUID commentId, String body) {
        DeliverableComment comment = ownComment(current, enrollmentId, activityId, commentId);
        comment.edit(required(body, "Écrivez un message."), clock.instant());
        return comments.saveAndFlush(comment);
    }

    @Transactional
    public void deleteComment(CurrentMember current, UUID enrollmentId, UUID activityId, UUID commentId) {
        DeliverableComment comment = ownComment(current, enrollmentId, activityId, commentId);
        comment.delete(clock.instant());
        comments.flush();
    }

    // ------------------------------------------------------------------ interne

    private Context context(CurrentMember current, UUID enrollmentId, UUID activityId) {
        Enrollment enrollment = enrollments.findById(enrollmentId).orElseThrow(ApiException::notFound);
        Cohort cohort = cohorts.findById(enrollment.getCohortId()).orElseThrow(ApiException::notFound);
        Project project = projects.findById(enrollment.getProjectId()).orElseThrow(ApiException::notFound);
        boolean holder = project.isHeldBy(current.memberId());
        boolean reviewer = policy.canSee(current, cohort);
        if (!holder && !reviewer) throw ApiException.notFound();
        CohortActivity activity = cohortActivities.findById(activityId)
                .filter(a -> a.isLive() && a.getCohortId().equals(cohort.getId()) && a.appliesTo(enrollmentId) && a.getDeliverableFormat() != null)
                .orElseThrow(ApiException::notFound);
        CohortStep step = cohortSteps.findById(activity.getCohortStepId()).orElse(null);
        return new Context(enrollment, cohort, project, activity, step, holder, reviewer);
    }

    private View view(Context c) {
        Deliverable d = deliverables.findByEnrollmentIdAndCohortActivityId(c.enrollment().getId(), c.activity().getId()).orElse(null);
        DeliverableStatus status = d == null ? DeliverableStatus.TO_SUBMIT : d.getStatus();
        List<DeliverableVersion> submitted = d == null ? List.of() : versions.findAllByDeliverableIdAndNumberIsNotNullOrderByNumber(d.getId());
        DeliverableVersion draft = d == null || !c.holder() ? null : versions.findByDeliverableIdAndNumberIsNull(d.getId()).orElse(null);
        Map<UUID, StoredFile> attached = new LinkedHashMap<>();
        submitted.stream().filter(v -> v.getFileId() != null).forEach(v -> attached.put(v.getFileId(), files.get(v.getFileId())));

        LocalDate due = c.activity().dueDate(c.cohort().getStartDate());
        boolean correctionDue = false;
        if (status == DeliverableStatus.CHANGES_REQUESTED) {
            LocalDate fixed = comments.findAllByDeliverableIdOrderByCreatedAt(d.getId()).stream()
                    .filter(x -> x.getKind() == DeliverableComment.Kind.CHANGES_REQUESTED || x.getKind() == DeliverableComment.Kind.REOPENED)
                    .reduce((a, b) -> b).map(DeliverableComment::getCorrectionDueDate).orElse(null);
            if (fixed != null) {
                due = fixed;
                correctionDue = true;
            }
        }
        LocalDate today = cohortService.today();
        boolean open = status == DeliverableStatus.TO_SUBMIT || status == DeliverableStatus.CHANGES_REQUESTED;
        boolean late = open && due != null && due.isBefore(today) && c.enrollment().isActive();

        boolean active = c.enrollment().isActive();
        boolean canSubmit = c.holder() && active && open;
        Activity.DeliverableFormat format = c.activity().getDeliverableFormat();
        boolean draftable = format == Activity.DeliverableFormat.TEXT || format == Activity.DeliverableFormat.DOCUMENT;
        Rights rights = new Rights(canSubmit, canSubmit && draftable,
                c.reviewer() && active && status == DeliverableStatus.SUBMITTED,
                c.reviewer() && active && status == DeliverableStatus.APPROVED,
                true);
        DocumentTemplate template = format == Activity.DeliverableFormat.DOCUMENT && c.activity().getDocumentTemplateId() != null
                ? templates.findById(c.activity().getDocumentTemplateId()).orElse(null) : null;
        return new View(c, d, status, due, correctionDue, late, submitted, attached, draft, template, rights);
    }

    private void requireHolderCanSubmit(Context c) {
        if (!c.holder()) throw ApiException.forbidden("Seuls les porteurs du projet rendent ce livrable.");
        if (!c.enrollment().isActive()) throw ApiException.conflict("INVALID_TRANSITION", "Cette participation est terminée.");
    }

    private Context requireReviewer(CurrentMember current, UUID enrollmentId, UUID activityId) {
        Context c = context(current, enrollmentId, activityId);
        if (!c.reviewer()) throw ApiException.forbidden("Seuls les coachs de la cohorte et l'admin relisent ce livrable.");
        if (!c.enrollment().isActive()) throw ApiException.conflict("INVALID_TRANSITION", "Cette participation est terminée.");
        return c;
    }

    private Deliverable findOrCreate(Context c) {
        return deliverables.findByEnrollmentIdAndCohortActivityId(c.enrollment().getId(), c.activity().getId())
                .orElseGet(() -> deliverables.saveAndFlush(new Deliverable(c.cohort().getId(), c.enrollment().getId(), c.activity().getId())));
    }

    private Deliverable existing(Context c) {
        return deliverables.findByEnrollmentIdAndCohortActivityId(c.enrollment().getId(), c.activity().getId())
                .orElseThrow(() -> ApiException.conflict("INVALID_TRANSITION", "Rien n'a encore été rendu."));
    }

    /** Décision du coach : elle laisse sa trace dans le fil, rattachée à la dernière version. */
    private void decide(Context c, Deliverable d, CurrentMember current, DeliverableComment.Kind kind, String body, LocalDate due) {
        UUID versionId = versions.findAllByDeliverableIdAndNumberIsNotNullOrderByNumber(d.getId()).stream()
                .reduce((a, b) -> b).map(DeliverableVersion::getId).orElse(null);
        comments.save(new DeliverableComment(d.getId(), current.memberId(), kind, body, versionId, due));
        deliverables.flush();
        comments.flush();
    }

    /** Publie le fait (le module Notifications prévient qui de droit). */
    private void publish(DeliverableEvent.Kind kind, Context c, Deliverable d, CurrentMember current, Integer versionNumber,
                         String excerpt, LocalDate correctionDueDate) {
        Set<UUID> thread = new HashSet<>();
        if (kind == DeliverableEvent.Kind.COMMENTED) {
            comments.findAllByDeliverableIdOrderByCreatedAt(d.getId()).forEach(x -> thread.add(x.getAuthorMemberId()));
        }
        events.publishEvent(new DeliverableEvent(kind, current.organizationId(), current.memberId(), c.enrollment().getId(),
                c.activity().getId(), c.activity().getTitle(), c.project().getId(), c.project().getName(), c.cohort().getId(),
                c.cohort().getProgramId(), Set.copyOf(c.project().holderIds()), Set.copyOf(c.cohort().facilitatorIds()), Set.copyOf(thread),
                versionNumber, excerpt, correctionDueDate));
    }

    private DeliverableComment ownComment(CurrentMember current, UUID enrollmentId, UUID activityId, UUID commentId) {
        Context c = context(current, enrollmentId, activityId);
        Deliverable d = existing(c);
        DeliverableComment comment = comments.findById(commentId).filter(x -> x.getDeliverableId().equals(d.getId()))
                .orElseThrow(ApiException::notFound);
        if (!comment.editableBy(current.memberId(), clock.instant())) {
            throw ApiException.forbidden("Un message se modifie ou se supprime par son auteur, dans les 15 minutes.");
        }
        return comment;
    }

    private DocumentTemplate template(CohortActivity activity) {
        if (activity.getDocumentTemplateId() == null) throw ApiException.conflict("INVALID_STATE", "Aucun modèle de document n'est choisi.");
        return templates.findById(activity.getDocumentTemplateId()).orElseThrow(ApiException::notFound);
    }

    private static String required(String body, String message) {
        if (body == null || body.isBlank()) throw ApiException.invalid("body", "NOT_BLANK", message);
        return body.strip();
    }

    private static String cleanText(String text, boolean forSubmission) {
        String value = text == null ? "" : text.strip();
        if (forSubmission && value.isEmpty()) throw ApiException.invalid("text", "NOT_BLANK", "Le texte est vide.");
        if (value.length() > MAX_TEXT) throw ApiException.invalid("text", "SIZE", "Le texte dépasse 100 000 caractères.");
        return value;
    }

    /** Un lien web complet (http ou https), 2 048 caractères au plus. */
    static String cleanUrl(String url) {
        String value = url == null ? "" : url.strip();
        if (value.isEmpty()) throw ApiException.invalid("url", "NOT_BLANK", "Indiquez le lien.");
        if (value.length() > 2048) throw ApiException.invalid("url", "SIZE", "Le lien est trop long.");
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("url", "URL", "Le lien doit commencer par https:// (ou http://).");
        }
        return value;
    }

    /** Contenu d'un document : seulement les blocs du modèle, en texte ; au moins un bloc rempli pour le rendre. */
    private static String documentData(DocumentTemplate template, Map<String, String> data, boolean forSubmission) {
        Set<String> keys = new HashSet<>();
        JSON.readTree(template.getDefinition()).get("blocks").forEach(b -> keys.add(b.get("key").asString()));
        Map<String, String> clean = new LinkedHashMap<>();
        if (data != null) {
            data.forEach((k, v) -> {
                if (!keys.contains(k)) throw ApiException.invalid("document", "UNKNOWN_BLOCK", "Ce document contient un bloc inconnu.");
                String value = v == null ? "" : v.strip();
                if (value.length() > MAX_BLOCK) throw ApiException.invalid("document", "SIZE", "Un bloc dépasse 10 000 caractères.");
                if (!value.isEmpty()) clean.put(k, value);
            });
        }
        if (forSubmission && clean.isEmpty()) throw ApiException.invalid("document", "NOT_BLANK", "Le document est vide.");
        return JSON.writeValueAsString(clean);
    }

    public static Map<String, String> readDocument(String data) {
        Map<String, String> result = new LinkedHashMap<>();
        if (data == null) return result;
        JsonNode node = JSON.readTree(data);
        node.properties().forEach(e -> result.put(e.getKey(), e.getValue().asString()));
        return result;
    }
}
