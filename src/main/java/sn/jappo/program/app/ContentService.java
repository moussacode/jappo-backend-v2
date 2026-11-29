package sn.jappo.program.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.document.app.DocumentTemplateService;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ActivityRepository;
import sn.jappo.program.domain.ProgramRepositories.StepRepository;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Contenu d'un programme : étapes et activités ordonnées (docs/produit.md, § 5.2 et 6.2).
 * Toute modification exige l'admin ou un coach éditeur du programme (ProgramPolicy).
 * Les suppressions vont à la corbeille et s'annulent (restore) à la même place.
 */
@Service
public class ContentService {

    public record StepContent(Step step, List<Activity> activities) {
    }

    public record ProgramContent(Program program, boolean canEdit, List<StepContent> steps) {
    }

    private final ProgramService programs;
    private final StepRepository steps;
    private final ActivityRepository activities;
    private final ProgramPolicy policy;
    private final Ordering ordering;
    private final DocumentTemplateService templates;
    private final sn.jappo.resource.app.ResourceService resourceService;
    private final Clock clock;

    public ContentService(ProgramService programs, StepRepository steps, ActivityRepository activities, ProgramPolicy policy,
                          Ordering ordering, DocumentTemplateService templates,
                          sn.jappo.resource.app.ResourceService resourceService, Clock clock) {
        this.programs = programs;
        this.steps = steps;
        this.activities = activities;
        this.policy = policy;
        this.ordering = ordering;
        this.templates = templates;
        this.resourceService = resourceService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ProgramContent content(CurrentMember current, UUID programId) {
        Program program = programs.live(programId);
        return content(current, program);
    }

    // ------------------------------------------------------------------ étapes

    @Transactional
    public Step addStep(CurrentMember current, UUID programId, String title, String description, Integer position) {
        Program program = editable(current, programId);
        List<Step> list = new ArrayList<>(liveSteps(program.getId()));
        Step step = steps.save(new Step(program.getId(), title.strip(), ProgramService.blankToNull(description), Ordering.INCOMING));
        steps.flush();
        list.add(Ordering.clamp(position, list.size()), step);
        ordering.renumber(list);
        return step;
    }

    @Transactional
    public Step updateStep(CurrentMember current, UUID stepId, String title, String description) {
        Step step = liveStep(stepId);
        editable(current, step.getProgramId());
        step.update(title.strip(), ProgramService.blankToNull(description));
        return step;
    }

    @Transactional
    public ProgramContent moveStep(CurrentMember current, UUID stepId, int position) {
        Step step = liveStep(stepId);
        Program program = editable(current, step.getProgramId());
        List<Step> list = new ArrayList<>(liveSteps(program.getId()));
        list.remove(step);
        list.add(Ordering.clamp(position, list.size()), step);
        ordering.renumber(list);
        return content(current, program);
    }

    /** Copie de l'étape et de ses activités, juste après elle. */
    @Transactional
    public StepContent duplicateStep(CurrentMember current, UUID stepId) {
        Step source = liveStep(stepId);
        Program program = editable(current, source.getProgramId());
        List<Step> list = new ArrayList<>(liveSteps(program.getId()));
        Step copy = steps.save(new Step(program.getId(), source.getTitle(), source.getDescription(), Ordering.INCOMING));
        steps.flush();
        list.add(list.indexOf(source) + 1, copy);
        ordering.renumber(list);
        List<Activity> copies = new ArrayList<>();
        for (Activity activity : liveActivities(source.getId())) {
            Activity duplicate = new Activity(copy.getId(), activity.content(), activity.getPosition());
            duplicate.attachResources(activity.resourceIds(), activity.getOrganizationId());
            copies.add(activities.save(duplicate));
        }
        return new StepContent(copy, copies);
    }

    /** Corbeille : l'étape et ses activités disparaissent du programme ; restore les remet en place. */
    @Transactional
    public void deleteStep(CurrentMember current, UUID stepId) {
        Step step = liveStep(stepId);
        Program program = editable(current, step.getProgramId());
        step.delete(clock.instant());
        steps.flush();
        ordering.renumber(liveSteps(program.getId()));
    }

    @Transactional
    public StepContent restoreStep(CurrentMember current, UUID stepId) {
        Step step = steps.findById(stepId).filter(Step::isDeleted).orElseThrow(ApiException::notFound);
        Program program = editable(current, step.getProgramId());
        int wanted = step.getPosition();
        ordering.park(step);
        step.restore();
        steps.flush();
        List<Step> list = new ArrayList<>(liveSteps(program.getId()));
        list.remove(step);
        list.add(Ordering.clamp(wanted, list.size()), step);
        ordering.renumber(list);
        return new StepContent(step, liveActivities(step.getId()));
    }

    // ------------------------------------------------------------------ activités

    @Transactional
    public Activity addActivity(CurrentMember current, UUID stepId, Activity.Content content, Integer position, List<UUID> resourceIds) {
        Step step = liveStep(stepId);
        editable(current, step.getProgramId());
        checkContent(content);
        List<Activity> list = new ArrayList<>(liveActivities(step.getId()));
        Activity draft = new Activity(step.getId(), normalize(content), Ordering.INCOMING);
        if (resourceIds != null) {
            resourceService.checkAttachable(resourceIds, java.util.Set.of());
            draft.attachResources(resourceIds, current.organizationId());
        }
        Activity activity = activities.save(draft);
        activities.flush();
        list.add(Ordering.clamp(position, list.size()), activity);
        ordering.renumber(list);
        return activity;
    }

    @Transactional
    public Activity updateActivity(CurrentMember current, UUID activityId, Activity.Content content, List<UUID> resourceIds) {
        Activity activity = liveActivity(activityId);
        editable(current, liveStep(activity.getStepId()).getProgramId());
        checkContent(content);
        activity.apply(normalize(content));
        // Ressources jointes : les cohortes déjà lancées gardent leur copie (docs/modele-donnees.md, § 3)
        if (resourceIds != null) {
            resourceService.checkAttachable(resourceIds, activity.resourceIds());
            activity.attachResources(resourceIds, current.organizationId());
            activities.flush();
        }
        return activity;
    }

    /** Réordonner dans l'étape, ou envoyer vers une autre étape du même programme. */
    @Transactional
    public ProgramContent moveActivity(CurrentMember current, UUID activityId, UUID targetStepId, int position) {
        Activity activity = liveActivity(activityId);
        Step source = liveStep(activity.getStepId());
        Program program = editable(current, source.getProgramId());
        Step target = targetStepId == null ? source : liveStep(targetStepId);
        if (!target.getProgramId().equals(program.getId())) {
            throw ApiException.invalid("stepId", "OTHER_PROGRAM", "L'étape de destination appartient à un autre programme.");
        }
        if (!target.equals(source)) {
            ordering.park(activity);
            activity.moveTo(target.getId());
            activities.flush();
            ordering.renumber(liveActivities(source.getId()));
        }
        List<Activity> list = new ArrayList<>(liveActivities(target.getId()));
        list.remove(activity);
        list.add(Ordering.clamp(position, list.size()), activity);
        ordering.renumber(list);
        return content(current, program);
    }

    @Transactional
    public Activity duplicateActivity(CurrentMember current, UUID activityId) {
        Activity source = liveActivity(activityId);
        editable(current, liveStep(source.getStepId()).getProgramId());
        List<Activity> list = new ArrayList<>(liveActivities(source.getStepId()));
        Activity draft = new Activity(source.getStepId(), source.content(), Ordering.INCOMING);
        draft.attachResources(source.resourceIds(), source.getOrganizationId());
        Activity copy = activities.save(draft);
        activities.flush();
        list.add(list.indexOf(source) + 1, copy);
        ordering.renumber(list);
        return copy;
    }

    @Transactional
    public void deleteActivity(CurrentMember current, UUID activityId) {
        Activity activity = liveActivity(activityId);
        editable(current, liveStep(activity.getStepId()).getProgramId());
        activity.delete(clock.instant());
        activities.flush();
        ordering.renumber(liveActivities(activity.getStepId()));
    }

    @Transactional
    public Activity restoreActivity(CurrentMember current, UUID activityId) {
        Activity activity = activities.findById(activityId).filter(Activity::isDeleted).orElseThrow(ApiException::notFound);
        Step step = steps.findById(activity.getStepId()).orElseThrow(ApiException::notFound);
        if (step.isDeleted()) {
            throw ApiException.conflict("INVALID_TRANSITION", "Son étape a été supprimée : restaurez d'abord l'étape.");
        }
        editable(current, step.getProgramId());
        int wanted = activity.getPosition();
        ordering.park(activity);
        activity.restore();
        activities.flush();
        List<Activity> list = new ArrayList<>(liveActivities(step.getId()));
        list.remove(activity);
        list.add(Ordering.clamp(wanted, list.size()), activity);
        ordering.renumber(list);
        return activity;
    }

    // ------------------------------------------------------------------ interne

    private ProgramContent content(CurrentMember current, Program program) {
        steps.flush();
        List<Step> list = liveSteps(program.getId());
        Map<UUID, List<Activity>> byStep = list.isEmpty() ? Map.of()
                : activities.findAllByStepIdInAndDeletedAtIsNullOrderByPosition(list.stream().map(Step::getId).toList())
                .stream().collect(Collectors.groupingBy(Activity::getStepId));
        return new ProgramContent(program, policy.canEditContent(current, program),
                list.stream().map(s -> new StepContent(s, byStep.getOrDefault(s.getId(), List.of()))).toList());
    }

    private Program editable(CurrentMember current, UUID programId) {
        Program program = programs.live(programId);
        policy.checkCanEditContent(current, program);
        return program;
    }

    private List<Step> liveSteps(UUID programId) {
        return steps.findAllByProgramIdAndDeletedAtIsNullOrderByPosition(programId);
    }

    private List<Activity> liveActivities(UUID stepId) {
        return activities.findAllByStepIdAndDeletedAtIsNullOrderByPosition(stepId);
    }

    private Step liveStep(UUID id) {
        return steps.findById(id).filter(s -> !s.isDeleted()).orElseThrow(ApiException::notFound);
    }

    private Activity liveActivity(UUID id) {
        return activities.findById(id).filter(a -> !a.isDeleted()).orElseThrow(ApiException::notFound);
    }

    /** Un document modèle exige son modèle, et un modèle n'a de sens que pour un document. */
    private void checkContent(Activity.Content content) {
        if (content.deliverableFormat() == Activity.DeliverableFormat.DOCUMENT) {
            if (content.documentTemplateId() == null || templates.find(content.documentTemplateId()).isEmpty()) {
                throw ApiException.invalid("documentTemplateId", "TEMPLATE_REQUIRED", "Choisissez le modèle de document à remplir.");
            }
        }
    }

    private static Activity.Content normalize(Activity.Content c) {
        return new Activity.Content(c.title().strip(), ProgramService.blankToNull(c.description()), c.kind(), c.required(),
                c.dueOffsetDays(), c.deliverableFormat(), c.documentTemplateId());
    }
}
