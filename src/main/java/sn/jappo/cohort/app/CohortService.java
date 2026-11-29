package sn.jappo.cohort.app;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortStepRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.organization.app.CohortEnrollmentPort;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.program.app.CohortUsage;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ActivityRepository;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.program.domain.ProgramRepositories.StepRepository;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Cohortes : lancement (copie du contenu du programme, docs/produit.md § 6.3), modification,
 * coachs, suppression, clôture avec une issue par projet (§ 5.6) dont la promotion (§ 6.6).
 * Implémente aussi ce que demandent les modules Structure (invitation dans une cohorte) et
 * Programmes (nombre de cohortes d'un programme).
 */
@Service
public class CohortService implements CohortEnrollmentPort, CohortUsage {

    /** Issue choisie à la clôture pour une participation en cours. */
    public enum CloseOutcome { COMPLETED, ON_HOLD, DROPPED, PROMOTE }

    public record OutcomeChoice(UUID enrollmentId, CloseOutcome outcome, UUID targetCohortId, String reason) {
    }

    private final CohortRepository cohorts;
    private final CohortStepRepository cohortSteps;
    private final CohortActivityRepository cohortActivities;
    private final ProjectRepository projects;
    private final EnrollmentRepository enrollments;
    private final ProgramRepository programs;
    private final StepRepository steps;
    private final ActivityRepository activities;
    private final MemberRepository members;
    private final OrganizationRepository organizations;
    private final CohortPolicy policy;
    private final sn.jappo.resource.app.ResourceService resourceService;
    private final Clock clock;

    public CohortService(CohortRepository cohorts, CohortStepRepository cohortSteps, CohortActivityRepository cohortActivities,
                         ProjectRepository projects, EnrollmentRepository enrollments, ProgramRepository programs,
                         StepRepository steps, ActivityRepository activities, MemberRepository members,
                         OrganizationRepository organizations, CohortPolicy policy,
                         sn.jappo.resource.app.ResourceService resourceService, Clock clock) {
        this.resourceService = resourceService;
        this.cohorts = cohorts;
        this.cohortSteps = cohortSteps;
        this.cohortActivities = cohortActivities;
        this.projects = projects;
        this.enrollments = enrollments;
        this.programs = programs;
        this.steps = steps;
        this.activities = activities;
        this.members = members;
        this.organizations = organizations;
        this.policy = policy;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ lecture

    /** Cohortes visibles : toutes pour l'admin, les siennes pour un coach. */
    @Transactional(readOnly = true)
    public List<Cohort> list(CurrentMember current, UUID programId, Cohort.Status status) {
        List<Cohort> all = current.is(MemberRole.ADMIN)
                ? (programId == null ? cohorts.findAllByOrderByStartDateDesc() : cohorts.findAllByProgramIdOrderByStartDateDesc(programId))
                : cohorts.findAllByFacilitator(current.memberId());
        LocalDate today = today();
        return all.stream()
                .filter(c -> programId == null || c.getProgramId().equals(programId))
                .filter(c -> status == null || c.status(today) == status)
                .toList();
    }

    @Transactional(readOnly = true)
    public Cohort get(CurrentMember current, UUID id) {
        Cohort cohort = cohorts.findById(id).orElseThrow(ApiException::notFound);
        policy.checkCanSee(current, cohort);
        return cohort;
    }

    // ------------------------------------------------------------------ cycle de vie

    /** Lance une cohorte : elle reçoit une copie des étapes et activités du programme. */
    @Transactional
    public Cohort launch(CurrentMember current, UUID programId, String name, LocalDate start, LocalDate plannedEnd,
                         Set<UUID> facilitatorIds) {
        Program program = programs.findById(programId).filter(p -> !p.isDeleted()).orElseThrow(ApiException::notFound);
        if (program.isArchived()) {
            throw ApiException.conflict("INVALID_TRANSITION", "Ce programme est archivé : désarchivez-le pour lancer une cohorte.");
        }
        checkDates(start, plannedEnd);
        checkFacilitators(facilitatorIds);
        Cohort cohort = new Cohort(programId, name.strip(), start, plannedEnd);
        cohort.replaceFacilitators(facilitatorIds, current.organizationId());
        try {
            cohort = cohorts.saveAndFlush(cohort);
        } catch (DataIntegrityViolationException e) {
            throw duplicateName();
        }
        copyContent(program, cohort);
        return cohort;
    }

    private void copyContent(Program program, Cohort cohort) {
        List<Step> programSteps = steps.findAllByProgramIdAndDeletedAtIsNullOrderByPosition(program.getId());
        Map<UUID, List<Activity>> byStep = programSteps.isEmpty() ? Map.of()
                : activities.findAllByStepIdInAndDeletedAtIsNullOrderByPosition(programSteps.stream().map(Step::getId).toList())
                .stream().collect(Collectors.groupingBy(Activity::getStepId));
        for (int i = 0; i < programSteps.size(); i++) {
            Step step = programSteps.get(i);
            CohortStep copy = cohortSteps.save(new CohortStep(cohort.getId(), step.getId(), step.getTitle(), step.getDescription(), i));
            for (Activity activity : byStep.getOrDefault(step.getId(), List.of())) {
                cohortActivities.save(CohortActivity.copyOf(activity, cohort.getId(), copy.getId()));
            }
        }
    }

    /** Nom et dates. Les échéances suivent la date de début, sauf celles ajustées à la main. */
    @Transactional
    public Cohort update(CurrentMember current, UUID id, int version, String name, LocalDate start, LocalDate plannedEnd) {
        Cohort cohort = get(current, id);
        if (cohort.getVersion() != version) {
            throw ApiException.conflict("VERSION_CONFLICT", "Quelqu'un a modifié cette cohorte entre-temps. Rechargez la page.");
        }
        if (cohort.isClosed()) throw ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est close.");
        checkDates(start, plannedEnd);
        cohort.update(name.strip(), start, plannedEnd);
        try {
            cohorts.flush();
        } catch (DataIntegrityViolationException e) {
            throw duplicateName();
        }
        return cohort;
    }

    @Transactional
    public Cohort replaceFacilitators(CurrentMember current, UUID id, Set<UUID> facilitatorIds) {
        Cohort cohort = get(current, id);
        checkFacilitators(facilitatorIds);
        cohort.replaceFacilitators(facilitatorIds, current.organizationId());
        cohorts.flush();
        return cohort;
    }

    /** Échéance ajustée à la main pour la cohorte (null : revenir à début + N jours). */
    @Transactional
    public CohortActivity overrideDueDate(CurrentMember current, UUID cohortActivityId, LocalDate date) {
        CohortActivity activity = cohortActivities.findById(cohortActivityId).filter(CohortActivity::isLive).orElseThrow(ApiException::notFound);
        Cohort cohort = get(current, activity.getCohortId());
        if (cohort.isClosed()) throw ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est close.");
        activity.overrideDueDate(date);
        return activity;
    }

    /** Ressources jointes à une activité de la cohorte (copie propre à la cohorte). Admin et coachs de la cohorte. */
    @Transactional
    public CohortActivity attachResources(CurrentMember current, UUID cohortActivityId, List<UUID> resourceIds) {
        CohortActivity activity = cohortActivities.findById(cohortActivityId).filter(CohortActivity::isLive).orElseThrow(ApiException::notFound);
        Cohort cohort = get(current, activity.getCohortId());
        if (cohort.isClosed()) throw ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est close.");
        resourceService.checkAttachable(resourceIds, activity.resourceIds());
        activity.attachResources(resourceIds, current.organizationId());
        cohortActivities.flush();
        return activity;
    }

    /** Seulement sans historique : aucun projet, aucune invitation. Sinon on la clôt. */
    @Transactional
    public void delete(CurrentMember current, UUID id) {
        Cohort cohort = get(current, id);
        if (enrollments.countByCohortId(id) > 0) {
            throw ApiException.conflict("HAS_HISTORY", "Cette cohorte a des projets : clôturez-la plutôt que de la supprimer.");
        }
        cohortActivities.deleteAll(cohortActivities.findAllByCohortIdAndDeletedAtIsNullOrderByPosition(id));
        cohortActivities.flush();
        cohortSteps.deleteAll(cohortSteps.findAllByCohortIdOrderByPosition(id));
        cohortSteps.flush();
        try {
            cohorts.delete(cohort);
            cohorts.flush();
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("HAS_HISTORY", "Des invitations ont été envoyées pour cette cohorte : clôturez-la plutôt que de la supprimer.");
        }
    }

    /**
     * Clôture : une issue par participation en cours (terminé, à revoir, abandonné, ou promotion vers
     * une cohorte à venir ou en cours du programme suivant). La cohorte passe à « Terminée ».
     */
    @Transactional
    public Cohort close(CurrentMember current, UUID id, List<OutcomeChoice> choices) {
        Cohort cohort = get(current, id);
        if (cohort.isClosed()) throw ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est déjà close.");
        Map<UUID, OutcomeChoice> byEnrollment = choices.stream()
                .collect(Collectors.toMap(OutcomeChoice::enrollmentId, Function.identity(), (a, b) -> b));
        List<Enrollment> active = enrollments.findAllByCohortIdOrderByStartedAt(id).stream().filter(Enrollment::isActive).toList();
        for (Enrollment enrollment : active) {
            OutcomeChoice choice = byEnrollment.get(enrollment.getId());
            if (choice == null) {
                throw ApiException.invalid("outcomes", "OUTCOME_REQUIRED", "Choisissez une issue pour chaque projet encore en cours.");
            }
            end(current, cohort, enrollment, choice);
        }
        cohort.close(current.memberId(), clock.instant());
        return cohort;
    }

    /** Met fin à une participation ; pour une promotion, ouvre la participation suivante. */
    void end(CurrentMember current, Cohort cohort, Enrollment enrollment, OutcomeChoice choice) {
        String reason = choice.reason() == null || choice.reason().isBlank() ? null : choice.reason().strip();
        if (choice.outcome() != CloseOutcome.PROMOTE) {
            enrollment.end(Enrollment.Outcome.valueOf(choice.outcome().name()), reason, current.memberId(), clock.instant());
            return;
        }
        Cohort target = promotionTarget(cohort, choice.targetCohortId());
        enrollment.end(Enrollment.Outcome.COMPLETED, reason, current.memberId(), clock.instant());
        enrollments.flush(); // libère la place : un projet n'a qu'une participation en cours
        Enrollment next = enrollments.saveAndFlush(new Enrollment(enrollment.getProjectId(), target.getId(), clock.instant()));
        enrollment.promotedTo(next.getId());
    }

    /** Une cohorte à venir ou en cours du programme suivant. */
    private Cohort promotionTarget(Cohort from, UUID targetId) {
        Program program = programs.findById(from.getProgramId()).orElseThrow(ApiException::notFound);
        if (program.getNextProgramId() == null) {
            throw ApiException.invalid("targetCohortId", "NO_NEXT_PROGRAM", "Ce programme n'a pas de programme suivant : définissez-le pour promouvoir.");
        }
        Cohort target = targetId == null ? null : cohorts.findById(targetId).orElse(null);
        if (target == null || !target.getProgramId().equals(program.getNextProgramId()) || target.isClosed()) {
            throw ApiException.invalid("targetCohortId", "INVALID_TARGET", "Choisissez une cohorte à venir ou en cours du programme suivant.");
        }
        return target;
    }

    // ------------------------------------------------------------------ module Structure (invitations)

    @Override
    @Transactional(readOnly = true)
    public void checkCanInviteInto(CurrentMember inviter, UUID cohortId) {
        Cohort cohort = cohorts.findById(cohortId).orElseThrow(() ->
                ApiException.invalid("cohortId", "NOT_FOUND", "Cette cohorte n'existe pas."));
        if (!policy.canSee(inviter, cohort)) {
            throw ApiException.forbidden("Vous ne pouvez inviter que dans les cohortes dont vous êtes coach.");
        }
        if (cohort.isClosed()) throw ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est close.");
    }

    @Override
    public void enrollNewParticipant(UUID memberId, UUID cohortId, String proposedProjectName, String firstName) {
        enroll(memberId, cohortId, proposedProjectName, firstName);
    }

    @Override
    public void addHolder(UUID memberId, UUID projectId) {
        Project project = projects.findById(projectId).orElseThrow(() ->
                ApiException.conflict("INVALID_TRANSITION", "Ce projet n'existe plus."));
        project.addHolder(memberId, TenantContext.require());
    }

    @Override
    public java.util.Optional<String> projectName(UUID projectId) {
        return projects.findById(projectId).map(Project::getName);
    }

    /** Crée le projet de l'entrepreneur et sa participation à la cohorte. */
    public Enrollment enroll(UUID memberId, UUID cohortId, String proposedProjectName, String firstName) {
        Cohort cohort = cohorts.findById(cohortId).filter(c -> !c.isClosed()).orElseThrow(() ->
                ApiException.conflict("INVALID_TRANSITION", "Cette cohorte est close : demandez une nouvelle invitation."));
        String name = proposedProjectName == null || proposedProjectName.isBlank() ? "Projet de " + firstName : proposedProjectName.strip();
        Project project = projects.save(new Project(name, memberId, TenantContext.require()));
        return enrollments.save(new Enrollment(project.getId(), cohort.getId(), clock.instant()));
    }

    // ------------------------------------------------------------------ module Programmes

    @Override
    public long countCohorts(UUID programId) {
        return cohorts.countByProgramId(programId);
    }

    // ------------------------------------------------------------------ interne

    /** La date du jour dans le fuseau de la structure. */
    public LocalDate today() {
        return LocalDate.now(clock.withZone(zone()));
    }

    public ZoneId zone() {
        return organizations.findById(TenantContext.require()).map(o -> ZoneId.of(o.getTimezone())).orElse(ZoneId.of("UTC"));
    }

    private static void checkDates(LocalDate start, LocalDate plannedEnd) {
        if (plannedEnd.isBefore(start)) {
            throw ApiException.invalid("plannedEndDate", "DATE_BEFORE_START", "La date de fin doit suivre la date de début.");
        }
    }

    private void checkFacilitators(Set<UUID> ids) {
        Map<UUID, Member> found = members.findAllById(ids).stream().collect(Collectors.toMap(Member::getId, Function.identity()));
        for (UUID id : ids) {
            Member m = found.get(id);
            if (m == null || !m.isActive() || m.getRole() == MemberRole.PARTICIPANT) {
                throw ApiException.invalid("facilitatorIds", "NOT_A_COACH", "Les coachs d'une cohorte sont des coachs ou des admins de la structure.");
            }
        }
    }

    private static ApiException duplicateName() {
        return ApiException.conflict("DUPLICATE", "Une cohorte porte déjà ce nom dans ce programme.");
    }
}
