package sn.jappo.assistant.app;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.Progress;
import sn.jappo.cohort.app.TrackingService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.cohort.domain.Project;
import sn.jappo.deliverable.app.DeliverableService;
import sn.jappo.deliverable.domain.DeliverableComment;
import sn.jappo.deliverable.domain.DeliverableVersion;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.meeting.app.MeetingService;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.resource.app.ResourceRef;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.shared.security.CurrentMember;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Ce que l'assistant sait au moment de répondre : le projet suivi, son parcours, l'activité ouverte
 * (consignes, ressources, livrable et retours), ou la cohorte. Tout passe par les services métier,
 * avec leurs vérifications de droits : un entrepreneur n'y voit que son projet, un coach ses cohortes.
 */
@Component
public class AssistantContext {

    /** Sur quoi porte la question. */
    public record Subject(UUID enrollmentId, UUID projectId, UUID activityId, UUID cohortId) {
    }

    /** Le contexte prêt à donner au modèle, et l'étiquette montrée à la personne (« AgriFresh · Persona »). */
    public record Built(String text, String label, UUID enrollmentId, UUID activityId, UUID cohortId) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMMM 'à' HH'h'mm", Locale.FRENCH);
    private static final int MAX_DELIVERABLE = 12_000;

    private final TrackingService tracking;
    private final CohortService cohortService;
    private final DeliverableService deliverables;
    private final ResourceService resources;
    private final MeetingService meetings;
    private final People people;
    private final DocumentText documents;

    public AssistantContext(TrackingService tracking, CohortService cohortService, DeliverableService deliverables,
                            ResourceService resources, MeetingService meetings, People people, DocumentText documents) {
        this.documents = documents;
        this.tracking = tracking;
        this.cohortService = cohortService;
        this.deliverables = deliverables;
        this.resources = resources;
        this.meetings = meetings;
        this.people = people;
    }

    @Transactional(readOnly = true)
    public Built build(CurrentMember current, Subject subject) {
        StringBuilder s = new StringBuilder();
        s.append("Aujourd'hui : ").append(DAY.format(cohortService.today())).append(".\n");
        s.append("La personne qui écrit : ").append(name(current.memberId())).append(", ").append(roleLabel(current))
                .append(" (membre_id ").append(current.memberId()).append(").\n");
        s.append("Les identifiants entre parenthèses servent aux actions : ne les montre pas à la personne.\n");

        UUID enrollmentId = subject.enrollmentId();
        if (enrollmentId == null && subject.projectId() != null) {
            enrollmentId = tracking.project(current, subject.projectId()).view().enrollment().getId();
        }
        if (enrollmentId == null && current.is(MemberRole.PARTICIPANT)) {
            // Un entrepreneur parle de son projet en cours, même sans l'avoir précisé
            enrollmentId = tracking.journey(current).stream()
                    .filter(j -> j.view().enrollment().isActive()).map(j -> j.view().enrollment().getId()).findFirst().orElse(null);
        }
        if (enrollmentId != null) {
            TrackingService.Journey journey = tracking.enrollment(current, enrollmentId);
            String label = journey.project().getName();
            project(s, journey);
            CohortActivity activity = subject.activityId() == null ? null : activity(s, current, journey, subject.activityId());
            if (activity != null) label += " · " + activity.getTitle();
            upcoming(s, current, journey.cohort().getId(), enrollmentId);
            return new Built(s.toString(), label, enrollmentId, activity == null ? null : activity.getId(), journey.cohort().getId());
        }
        if (subject.cohortId() != null && !current.is(MemberRole.PARTICIPANT)) {
            Cohort cohort = cohortService.get(current, subject.cohortId());
            cohort(s, current, cohort);
            upcoming(s, current, cohort.getId(), null);
            return new Built(s.toString(), cohort.getName(), null, null, cohort.getId());
        }
        if (!current.is(MemberRole.PARTICIPANT)) {
            myCohorts(s, current);
            upcoming(s, current, null, null);
        } else {
            s.append("\nAucun projet n'est ouvert : réponds de façon générale.\n");
        }
        return new Built(s.toString(), null, null, null, null);
    }

    // ------------------------------------------------------------------ projet

    private void project(StringBuilder s, TrackingService.Journey j) {
        Project p = j.project();
        Progress.Result progress = j.view().progress();
        s.append("\n## Projet : ").append(p.getName()).append(" (participation_id ").append(j.view().enrollment().getId()).append(")\n");
        line(s, "Accroche", p.getTagline());
        line(s, "Description", p.getDescription());
        line(s, "Secteur", p.getSector());
        line(s, "Ville", p.getCity());
        s.append("Porteurs : ").append(String.join(", ", p.holderIds().stream().map(this::nameWithId).sorted().toList())).append('\n');
        s.append("Programme : ").append(j.program().getTitle()).append(" · cohorte ").append(j.cohort().getName())
                .append(" (cohorte_id ").append(j.cohort().getId()).append(")\n");
        s.append("Coachs de la cohorte : ").append(String.join(", ", j.cohort().facilitatorIds().stream().map(this::nameWithId).sorted().toList()))
                .append('\n');
        s.append("Statut : ").append(j.view().enrollment().status()).append(" · avancement ").append(progress.percent()).append(" % (")
                .append(progress.done()).append(" activités requises faites sur ").append(progress.required()).append(")\n");
        s.append("Étape en cours : ").append(progress.currentStep() == null ? "parcours terminé" : progress.currentStep().getTitle());
        if (progress.currentStep() != null) s.append(" (depuis ").append(progress.daysInStep()).append(" jours)");
        s.append('\n');
        s.append("\n### Parcours (étapes et activités)\n");
        for (Progress.StepStatus step : progress.steps()) {
            s.append("- Étape « ").append(step.step().getTitle()).append(" » : ").append(step.done()).append('/').append(step.required())
                    .append(" requises faites").append(step.complete() ? " (franchie)" : "").append('\n');
            for (Progress.ActivityStatus a : step.activities()) {
                s.append("  - ").append(a.activity().getTitle()).append(" (activite_id ").append(a.activity().getId()).append(") [")
                        .append(kind(a.activity())).append("] : ").append(state(a));
                if (a.dueDate() != null && a.state() != Progress.ActivityState.DONE) s.append(", échéance ").append(DAY.format(a.dueDate()));
                s.append('\n');
            }
        }
    }

    private CohortActivity activity(StringBuilder s, CurrentMember current, TrackingService.Journey j, UUID activityId) {
        Progress.ActivityStatus found = j.view().progress().steps().stream().flatMap(st -> st.activities().stream())
                .filter(a -> a.activity().getId().equals(activityId)).findFirst().orElse(null);
        // Une activité d'un autre parcours (lien périmé) : on parle du projet, sans l'activité
        if (found == null) return null;
        CohortActivity a = found.activity();
        s.append("\n## Activité ouverte : ").append(a.getTitle()).append(" (activite_id ").append(a.getId()).append(")\n");
        s.append("Type : ").append(kind(a)).append(" · état : ").append(state(found));
        if (found.dueDate() != null) s.append(" · échéance : ").append(DAY.format(found.dueDate()));
        s.append('\n');
        line(s, "Consignes", a.getDescription());
        Set<UUID> ids = a.resourceIds();
        if (!ids.isEmpty()) {
            s.append("Ressources jointes (à citer par leur titre) :\n");
            Map<UUID, ResourceRef> refs = resources.refs(ids);
            int read = 0;
            for (ResourceRef r : ResourceRef.sorted(ids, refs)) {
                s.append("- « ").append(r.title()).append(" »");
                if (r.description() != null && !r.description().isBlank()) s.append(" : ").append(r.description().strip());
                if (r.url() != null) s.append(" (").append(r.url()).append(')');
                else if (r.fileName() != null) s.append(" (fichier ").append(r.fileName()).append(')');
                s.append('\n');
                if (r.fileName() != null && read < 3) {
                    String text = documents.of(resources.get(r.id()).file());
                    if (text != null) {
                        read++;
                        s.append("  Contenu de « ").append(r.title()).append(" » :\n  \"\"\"\n").append(excerpt(text, 5_000)).append("\n  \"\"\"\n");
                    }
                }
            }
        }
        if (a.getDeliverableFormat() != null) deliverable(s, current, j, a);
        return a;
    }

    private void deliverable(StringBuilder s, CurrentMember current, TrackingService.Journey j, CohortActivity a) {
        DeliverableService.View view = deliverables.get(current, j.view().enrollment().getId(), a.getId());
        s.append("\n### Livrable attendu (format ").append(a.getDeliverableFormat()).append(") : ").append(status(view.status())).append('\n');
        DeliverableVersion latest = view.versions().stream().filter(v -> v.getNumber() != null)
                .max(Comparator.comparing(DeliverableVersion::getNumber)).orElse(null);
        DeliverableVersion shown = latest != null ? latest : view.draft();
        if (shown != null) {
            s.append(latest != null ? "Dernière version rendue (n°" + latest.getNumber() + ")" : "Brouillon en cours").append(" :\n");
            String body = content(shown);
            if (body == null && shown.getFileId() != null) {
                StoredFile file = deliverables.fileOf(shown);
                String text = documents.of(file);
                if (text != null) body = "(fichier « " + file.getOriginalName() + " »)\n" + text;
                else if (file != null) body = null;
                if (body == null) s.append("Fichier « ").append(file == null ? "?" : file.getOriginalName())
                        .append(" » : contenu non lisible ici (image ou format non pris en charge).\n");
            }
            if (body == null && shown.getLinkUrl() != null) s.append("Lien rendu : ").append(shown.getLinkUrl()).append('\n');
            else if (body != null) s.append("\"\"\"\n").append(clip(body)).append("\n\"\"\"\n");
        }
        List<DeliverableComment> thread = deliverables.comments(current, j.view().enrollment().getId(), a.getId()).stream()
                .filter(c -> c.getDeletedAt() == null).toList();
        if (!thread.isEmpty()) {
            s.append("Échanges sur le livrable (du plus ancien au plus récent) :\n");
            for (DeliverableComment c : thread.subList(Math.max(0, thread.size() - 10), thread.size())) {
                s.append("- ").append(name(c.getAuthorMemberId())).append(" (").append(c.getKind()).append(") : ")
                        .append(clipLine(c.getBody())).append('\n');
            }
        }
    }

    // ------------------------------------------------------------------ cohorte

    private void cohort(StringBuilder s, CurrentMember current, Cohort cohort) {
        s.append("\n## Cohorte : ").append(cohort.getName()).append(" (cohorte_id ").append(cohort.getId()).append(")\n");
        s.append("Du ").append(DAY.format(cohort.getStartDate())).append(" au ").append(DAY.format(cohort.getPlannedEndDate())).append('\n');
        s.append("Coachs : ").append(String.join(", ", cohort.facilitatorIds().stream().map(this::nameWithId).sorted().toList())).append('\n');
        s.append("\n### Projets (avancement, étape, retards, livrables à relire)\n");
        for (TrackingService.EnrollmentView v : tracking.enrollments(current, cohort.getId())) {
            Progress.Result p = v.progress();
            s.append("- ").append(v.project().getName()).append(" (participation_id ").append(v.enrollment().getId()).append(" ; porteurs : ")
                    .append(String.join(", ", v.project().holderIds().stream().map(this::nameWithId).toList()))
                    .append(") : ").append(v.enrollment().status()).append(", ").append(p.percent()).append(" %, étape « ")
                    .append(p.currentStep() == null ? "terminé" : p.currentStep().getTitle()).append(" » depuis ").append(p.daysInStep())
                    .append(" j, ").append(p.lateCount()).append(" activité(s) en retard, ").append(p.toReview()).append(" livrable(s) à relire\n");
        }
    }

    private void upcoming(StringBuilder s, CurrentMember current, UUID cohortId, UUID enrollmentId) {
        Instant now = Instant.now();
        List<MeetingService.View> next = meetings.list(current, now, now.plus(Duration.ofDays(30)), cohortId, enrollmentId).stream()
                .filter(v -> v.meeting().getCancelledAt() == null).limit(5).toList();
        if (next.isEmpty()) return;
        s.append("\n### Prochaines séances\n");
        for (MeetingService.View v : next) {
            s.append("- ").append(v.meeting().getTitle()).append(", ").append(WHEN.format(v.meeting().getStartsAt().atZone(cohortService.zone())))
                    .append(" (seance_id ").append(v.meeting().getId()).append(")\n");
        }
    }

    // ------------------------------------------------------------------ outils

    /** Les cohortes de la personne (équipe) et leurs projets, pour agir sans rien avoir ouvert. */
    private void myCohorts(StringBuilder s, CurrentMember current) {
        List<Cohort> list = cohortService.list(current, null, null).stream()
                .filter(c -> c.status(cohortService.today()) != Cohort.Status.CLOSED).limit(8).toList();
        if (list.isEmpty()) {
            s.append("\nAucune cohorte en cours.\n");
            return;
        }
        s.append("\n## Vos cohortes en cours\n");
        for (Cohort c : list) {
            s.append("- ").append(c.getName()).append(" (cohorte_id ").append(c.getId()).append(") ; projets : ");
            s.append(String.join(", ", tracking.enrollments(current, c.getId()).stream().filter(v -> v.enrollment().isActive())
                    .map(v -> v.project().getName() + " (participation_id " + v.enrollment().getId() + " ; porteurs : "
                            + String.join(", ", v.project().holderIds().stream().map(this::nameWithId).toList()) + ")")
                    .toList()));
            s.append('\n');
        }
    }

    private String nameWithId(UUID memberId) {
        return name(memberId) + " [membre_id " + memberId + "]";
    }

    private String name(UUID memberId) {
        People.Person p = people.of(Set.of(memberId)).get(memberId);
        return p == null ? "Ancien membre" : (p.firstName() + " " + p.lastName()).strip();
    }

    private static String roleLabel(CurrentMember current) {
        if (current.is(MemberRole.ADMIN)) return "administrateur de la structure";
        if (current.is(MemberRole.FACILITATOR)) return "coach";
        return "entrepreneur (porteur de projet)";
    }

    private static void line(StringBuilder s, String label, String value) {
        if (value != null && !value.isBlank()) s.append(label).append(" : ").append(value.strip()).append('\n');
    }

    private static String kind(CohortActivity a) {
        String base = switch (a.getKind()) {
            case TASK -> "tâche";
            case WORKSHOP -> "atelier";
            case RESOURCE -> "ressource à lire";
            case SESSION -> "séance";
        };
        return a.getDeliverableFormat() != null ? base + " avec livrable" : base;
    }

    private static String state(Progress.ActivityStatus a) {
        if (a.deliverable() != null) return status(a.deliverable()) + (a.state() == Progress.ActivityState.LATE ? " (en retard)" : "");
        return switch (a.state()) {
            case DONE -> "faite";
            case LATE -> "en retard";
            case TODO -> "à faire";
        };
    }

    private static String status(DeliverableStatus status) {
        return switch (status) {
            case TO_SUBMIT -> "à rendre";
            case SUBMITTED -> "rendu, en attente du retour du coach";
            case CHANGES_REQUESTED -> "à corriger";
            case APPROVED -> "validé";
        };
    }

    /** Le texte d'une version : texte libre, ou les champs d'un document (JSON). Null pour un fichier ou un lien. */
    private static String content(DeliverableVersion v) {
        if (v.getTextBody() != null && !v.getTextBody().isBlank()) return v.getTextBody();
        if (v.getDocumentData() != null && !v.getDocumentData().isBlank()) return v.getDocumentData();
        return null;
    }

    private static String clip(String text) {
        String clean = text.replaceAll("<[^>]+>", " ").replaceAll("[ \\t]+", " ").strip();
        return clean.length() > MAX_DELIVERABLE ? clean.substring(0, MAX_DELIVERABLE) + " […]" : clean;
    }

    private static String excerpt(String text, int max) {
        return text.length() > max ? text.substring(0, max) + " […]" : text;
    }

    private static String clipLine(String text) {
        String clean = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        return clean.length() > 600 ? clean.substring(0, 600) + " […]" : clean;
    }
}
