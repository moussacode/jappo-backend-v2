package sn.jappo.cohort.app;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortStepRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.document.app.DocumentTemplateService;
import sn.jappo.program.app.Ordering;
import sn.jappo.program.domain.Activity;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Activités ajoutées dans une cohorte (docs/produit.md, § 6.3) : pour toute la cohorte (COHORT) ou
 * ponctuelles pour un seul projet (ENROLLMENT). Le programme n'est jamais touché. Admin et coachs
 * de la cohorte, tant qu'elle n'est pas close. Les activités copiées du programme restent à leur
 * place et ne se modifient pas ici (seules leur échéance et leurs ressources s'ajustent).
 */
@Service
public class CohortContentService {

    private final CohortService cohorts;
    private final CohortStepRepository steps;
    private final CohortActivityRepository activities;
    private final EnrollmentRepository enrollments;
    private final ProjectRepository projects;
    private final DeliverableStates deliverables;
    private final DocumentTemplateService templates;
    private final ResourceService resources;
    private final Ordering ordering;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public CohortContentService(CohortService cohorts, CohortStepRepository steps, CohortActivityRepository activities,
                                EnrollmentRepository enrollments, ProjectRepository projects, DeliverableStates deliverables,
                                DocumentTemplateService templates, ResourceService resources, Ordering ordering,
                                ApplicationEventPublisher events, Clock clock) {
        this.cohorts = cohorts;
        this.steps = steps;
        this.activities = activities;
        this.enrollments = enrollments;
        this.projects = projects;
        this.deliverables = deliverables;
        this.templates = templates;
        this.resources = resources;
        this.ordering = ordering;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Ajoute une activité à une étape de la cohorte. Sans participation : pour tous les projets ;
     * avec : pour ce seul projet. Les porteurs concernés sont prévenus.
     */
    @Transactional
    public CohortActivity add(CurrentMember current, UUID stepId, Activity.Content content, LocalDate dueDateOverride,
                              UUID enrollmentId, Integer position, List<UUID> resourceIds) {
        CohortStep step = steps.findById(stepId).orElseThrow(ApiException::notFound);
        Cohort cohort = open(current, step.getCohortId());
        Enrollment target = enrollmentId == null ? null : enrollments.findById(enrollmentId)
                .filter(e -> e.getCohortId().equals(cohort.getId()) && e.isActive())
                .orElseThrow(() -> ApiException.invalid("enrollmentId", "UNKNOWN_ENROLLMENT", "Ce projet ne suit plus cette cohorte."));
        checkContent(content);
        List<CohortActivity> list = new ArrayList<>(activities.findAllByCohortStepIdAndDeletedAtIsNullOrderByPosition(step.getId()));
        CohortActivity draft = CohortActivity.added(cohort.getId(), step.getId(), enrollmentId, normalize(content), dueDateOverride,
                Ordering.INCOMING);
        if (resourceIds != null && !resourceIds.isEmpty()) {
            resources.checkAttachable(resourceIds, Set.of());
            draft.attachResources(resourceIds, current.organizationId());
        }
        CohortActivity activity = activities.saveAndFlush(draft);
        list.add(Ordering.clamp(position, list.size()), activity);
        ordering.renumber(list);
        announce(current, cohort, activity, target);
        return activity;
    }

    /** État complet d'une activité ajoutée dans la cohorte (le projet visé ne change pas). */
    @Transactional
    public CohortActivity update(CurrentMember current, UUID activityId, Activity.Content content, LocalDate dueDateOverride,
                                 List<UUID> resourceIds) {
        CohortActivity activity = added(live(activityId));
        open(current, activity.getCohortId());
        checkContent(content);
        activity.apply(normalize(content), dueDateOverride);
        if (resourceIds != null) {
            resources.checkAttachable(resourceIds, activity.resourceIds());
            activity.attachResources(resourceIds, current.organizationId());
        }
        activities.flush();
        return activity;
    }

    /** Réordonner dans l'étape, ou envoyer vers une autre étape de la même cohorte. */
    @Transactional
    public Cohort move(CurrentMember current, UUID activityId, UUID targetStepId, int position) {
        CohortActivity activity = added(live(activityId));
        Cohort cohort = open(current, activity.getCohortId());
        UUID sourceStepId = activity.getCohortStepId();
        UUID targetId = targetStepId == null ? sourceStepId : targetStepId;
        CohortStep target = steps.findById(targetId).orElseThrow(ApiException::notFound);
        if (!target.getCohortId().equals(cohort.getId())) {
            throw ApiException.invalid("stepId", "OTHER_COHORT", "L'étape de destination appartient à une autre cohorte.");
        }
        if (!targetId.equals(sourceStepId)) {
            ordering.park(activity);
            activity.moveTo(targetId);
            activities.flush();
            ordering.renumber(activities.findAllByCohortStepIdAndDeletedAtIsNullOrderByPosition(sourceStepId));
        }
        List<CohortActivity> list = new ArrayList<>(activities.findAllByCohortStepIdAndDeletedAtIsNullOrderByPosition(targetId));
        list.remove(activity);
        list.add(Ordering.clamp(position, list.size()), activity);
        ordering.renumber(list);
        return cohort;
    }

    /**
     * Seulement si aucun projet ne l'a commencée (livrable entamé ou case cochée) : sinon le travail
     * fait disparaîtrait du parcours. On propose alors de la rendre facultative.
     */
    @Transactional
    public void delete(CurrentMember current, UUID activityId) {
        CohortActivity activity = added(live(activityId));
        Cohort cohort = open(current, activity.getCohortId());
        List<Enrollment> concerned = enrollments.findAllByCohortIdOrderByStartedAt(cohort.getId()).stream()
                .filter(e -> activity.appliesTo(e.getId())).toList();
        boolean completed = concerned.stream().anyMatch(e -> e.completion(activity.getId()).isPresent());
        boolean started = deliverables.of(concerned.stream().map(Enrollment::getId).toList()).values().stream()
                .anyMatch(byActivity -> byActivity.containsKey(activity.getId()));
        if (completed || started) {
            throw ApiException.conflict("HAS_HISTORY", "Des projets ont déjà commencé cette activité : rendez-la facultative plutôt.");
        }
        activity.delete(clock.instant());
        activities.flush();
        ordering.renumber(activities.findAllByCohortStepIdAndDeletedAtIsNullOrderByPosition(activity.getCohortStepId()));
    }

    /** Annule une suppression : l'activité revient à sa place. */
    @Transactional
    public CohortActivity restore(CurrentMember current, UUID activityId) {
        CohortActivity activity = activities.findById(activityId).filter(a -> !a.isLive() && a.isAdded())
                .orElseThrow(ApiException::notFound);
        open(current, activity.getCohortId());
        int wanted = activity.getPosition();
        ordering.park(activity);
        activity.restore();
        activities.flush();
        List<CohortActivity> list = new ArrayList<>(activities.findAllByCohortStepIdAndDeletedAtIsNullOrderByPosition(activity.getCohortStepId()));
        list.remove(activity);
        list.add(Ordering.clamp(wanted, list.size()), activity);
        ordering.renumber(list);
        return activity;
    }

    // ------------------------------------------------------------------ interne

    /** Cohorte visible par la personne (admin, coachs de la cohorte) et encore ouverte. */
    private Cohort open(CurrentMember current, UUID cohortId) {
        Cohort cohort = cohorts.get(current, cohortId);
        if (cohort.isClosed()) throw ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est close.");
        return cohort;
    }

    private CohortActivity live(UUID id) {
        return activities.findById(id).filter(CohortActivity::isLive).orElseThrow(ApiException::notFound);
    }

    private static CohortActivity added(CohortActivity activity) {
        if (!activity.isAdded()) {
            throw ApiException.conflict("FROM_PROGRAM", "Cette activité vient du programme : seules son échéance et ses ressources "
                    + "s'ajustent dans la cohorte.");
        }
        return activity;
    }

    /** Prévient les porteurs des projets en cours concernés (un seul projet pour une activité ponctuelle). */
    private void announce(CurrentMember current, Cohort cohort, CohortActivity activity, Enrollment target) {
        List<Enrollment> concerned = target != null ? List.of(target)
                : enrollments.findAllByCohortIdOrderByStartedAt(cohort.getId()).stream().filter(Enrollment::isActive).toList();
        if (concerned.isEmpty()) return;
        List<Project> list = projects.findAllById(concerned.stream().map(Enrollment::getProjectId).toList());
        Set<UUID> holders = new HashSet<>();
        list.forEach(p -> holders.addAll(p.holderIds()));
        events.publishEvent(new CohortActivityEvent(current.organizationId(), current.memberId(), cohort.getId(), cohort.getProgramId(),
                activity.getId(), activity.getTitle(), target == null ? null : list.getFirst().getName(), Set.copyOf(holders)));
    }

    /** Un document modèle exige son modèle (comme dans le programme). */
    private void checkContent(Activity.Content content) {
        if (content.deliverableFormat() == Activity.DeliverableFormat.DOCUMENT
                && (content.documentTemplateId() == null || templates.find(content.documentTemplateId()).isEmpty())) {
            throw ApiException.invalid("documentTemplateId", "TEMPLATE_REQUIRED", "Choisissez le modèle de document à remplir.");
        }
    }

    private static Activity.Content normalize(Activity.Content c) {
        String description = c.description() == null || c.description().isBlank() ? null : c.description().strip();
        return new Activity.Content(c.title().strip(), description, c.kind(), c.required(), c.dueOffsetDays(),
                c.deliverableFormat(), c.documentTemplateId());
    }
}
