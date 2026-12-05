package sn.jappo.cohort.api.dto;

import sn.jappo.resource.app.ResourceRef;

import sn.jappo.cohort.domain.DeliverableStatus;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.Progress;
import sn.jappo.cohort.app.TrackingService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.program.domain.Activity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Corps des requêtes et réponses du module Cohortes (docs/api.md, § 8.4 et 8.5). */
public final class CohortDtos {

    private CohortDtos() {
    }

    // ------------------------------------------------------------------ requêtes

    public record LaunchRequest(@NotBlank @Size(max = 150) String name, @NotNull LocalDate startDate,
                                @NotNull LocalDate plannedEndDate, @NotNull @Size(max = 20) Set<UUID> facilitatorIds) {
    }

    public record UpdateRequest(@NotNull Integer version, @NotBlank @Size(max = 150) String name, @NotNull LocalDate startDate,
                                @NotNull LocalDate plannedEndDate) {
    }

    public record FacilitatorsRequest(@NotNull @Size(max = 20) Set<UUID> facilitatorIds) {
    }

    public record DueDateRequest(LocalDate dueDateOverride) {
    }

    /**
     * Activité ajoutée dans la cohorte. Échéance : `dueDateOverride` (date fixe) ou `dueOffsetDays`
     * (début + N jours). `enrollmentId` : pour ce seul projet (ignoré à la modification).
     */
    public record CohortActivityRequest(@NotBlank @Size(max = 200) String title, @Size(max = 100_000) String description,
                                        @NotNull Activity.Kind kind, Boolean required,
                                        @Min(0) @Max(730) Integer dueOffsetDays, LocalDate dueDateOverride,
                                        Activity.DeliverableFormat deliverableFormat, UUID documentTemplateId,
                                        UUID enrollmentId, @Min(0) @Max(500) Integer position,
                                        @Size(max = 50) List<UUID> resourceIds) {
        public Activity.Content content() {
            return new Activity.Content(title, description, kind, required == null || required, dueOffsetDays,
                    deliverableFormat, documentTemplateId);
        }
    }

    public record CohortMoveRequest(UUID stepId, @NotNull @Min(0) @Max(500) Integer position) {
    }

    public record OutcomeRequest(@NotNull UUID enrollmentId, @NotNull CohortService.CloseOutcome outcome, UUID targetCohortId,
                                 @Size(max = 2000) String reason) {
        public CohortService.OutcomeChoice choice() {
            return new CohortService.OutcomeChoice(enrollmentId, outcome, targetCohortId, reason);
        }
    }

    public record CloseRequest(@NotNull @Size(max = 500) List<@Valid OutcomeRequest> outcomes) {
    }

    // ------------------------------------------------------------------ réponses

    public record PersonResponse(UUID memberId, String firstName, String lastName) {
        static PersonResponse of(People.Person p) {
            return new PersonResponse(p.memberId(), p.firstName(), p.lastName());
        }

        static List<PersonResponse> of(Set<UUID> ids, Map<UUID, People.Person> names) {
            return ids.stream().map(names::get).filter(java.util.Objects::nonNull).map(PersonResponse::of)
                    .sorted(Comparator.comparing(PersonResponse::firstName)).toList();
        }
    }

    public record CohortResponse(UUID id, UUID programId, String name, LocalDate startDate, LocalDate plannedEndDate,
                                 Cohort.Status status, boolean endOverdue, Instant closedAt, List<PersonResponse> facilitators,
                                 int projectCount, Integer averageProgress, int lateCount, int toReviewCount, int version) {
        public static CohortResponse of(TrackingService.CohortSummary s, Map<UUID, People.Person> names, LocalDate today) {
            Cohort c = s.cohort();
            return new CohortResponse(c.getId(), c.getProgramId(), c.getName(), c.getStartDate(), c.getPlannedEndDate(), s.status(),
                    s.status() == Cohort.Status.IN_PROGRESS && c.getPlannedEndDate().isBefore(today), c.getClosedAt(),
                    PersonResponse.of(c.facilitatorIds(), names), s.projectCount(), s.averageProgress(), s.lateCount(),
                    s.toReviewCount(), c.getVersion());
        }
    }

    public record StepRef(UUID id, String title) {
    }

    public record EnrollmentResponse(UUID id, UUID projectId, String projectName, List<PersonResponse> holders,
                                     Enrollment.Status status, Instant startedAt, Instant endedAt, String outcomeReason,
                                     int progress, int requiredCount, int doneCount, StepRef currentStep, int lateCount,
                                     long daysInStep, int toReviewCount) {
        public static EnrollmentResponse of(TrackingService.EnrollmentView v, Map<UUID, People.Person> names) {
            Enrollment e = v.enrollment();
            Progress.Result p = v.progress();
            return new EnrollmentResponse(e.getId(), v.project().getId(), v.project().getName(),
                    PersonResponse.of(v.project().holderIds(), names), e.status(), e.getStartedAt(), e.getEndedAt(),
                    e.getOutcomeReason(), p.percent(), p.required(), p.done(),
                    p.currentStep() == null ? null : new StepRef(p.currentStep().getId(), p.currentStep().getTitle()),
                    e.isActive() ? p.lateCount() : 0, e.isActive() ? p.daysInStep() : 0, e.isActive() ? p.toReview() : 0);
        }
    }

    public record CohortActivityResponse(UUID id, String title, String description, Activity.Kind kind, boolean required,
                                         Activity.DeliverableFormat deliverableFormat, UUID documentTemplateId,
                                         Integer dueOffsetDays, LocalDate dueDate, LocalDate dueDateOverride,
                                         CohortActivity.Origin origin, UUID enrollmentId, List<ResourceRef> resources) {
        public static CohortActivityResponse of(CohortActivity a, LocalDate start, Map<UUID, ResourceRef> refs) {
            return new CohortActivityResponse(a.getId(), a.getTitle(), a.getDescription(), a.getKind(), a.isRequired(),
                    a.getDeliverableFormat(), a.getDocumentTemplateId(), a.getDueOffsetDays(), a.dueDate(start),
                    a.getDueDateOverride(), a.getOrigin(), a.getEnrollmentId(), ResourceRef.sorted(a.resourceIds(), refs));
        }
    }

    public record CohortStepResponse(UUID id, String title, String description, int position, List<CohortActivityResponse> activities) {
    }

    public record CohortContentResponse(UUID cohortId, LocalDate startDate, List<CohortStepResponse> items) {
        public static CohortContentResponse of(TrackingService.CohortContent c, Map<UUID, ResourceRef> refs) {
            LocalDate start = c.cohort().getStartDate();
            return new CohortContentResponse(c.cohort().getId(), start, c.steps().stream()
                    .map((CohortStep s) -> new CohortStepResponse(s.getId(), s.getTitle(), s.getDescription(), s.getPosition(),
                            c.activities().stream().filter(a -> a.getCohortStepId().equals(s.getId()))
                                    .map(a -> CohortActivityResponse.of(a, start, refs)).toList()))
                    .toList());
        }
    }

    public record DashboardResponse(UUID programId, List<CohortResponse> cohorts, List<TrackingService.StepDistribution> distribution,
                                    int finished, List<TrackingService.Alert> alerts) {
    }

    public record ProgramRef(UUID id, String title) {
    }

    /** Accueil d'un admin ou d'un coach (GET /home). */
    public record HomeResponse(List<ProgramRef> programs, List<CohortResponse> cohorts, List<TrackingService.Alert> alerts,
                               List<TrackingService.Upcoming> upcoming, int activeProjects, int finishedProjects) {
    }

    // ------------------------------------------------------------------ Mon parcours

    public record ActivityProgress(UUID id, String title, String description, Activity.Kind kind, boolean required,
                                   Activity.DeliverableFormat deliverableFormat, LocalDate dueDate, Progress.ActivityState state,
                                   Instant completedAt, DeliverableStatus deliverableStatus, int versionCount,
                                   List<ResourceRef> resources, CohortActivity.Origin origin) {
    }

    public record StepProgress(UUID id, String title, int required, int done, List<ActivityProgress> activities) {
    }

    public record Ref(UUID id, String title) {
    }

    /** Fiche du projet ; `title` garde le nom (compatibilité des écrans). */
    public record ProjectInfo(UUID id, String title, String tagline, String description, String sector, String city, String website,
                              boolean hasLogo, int version) {
        public static ProjectInfo of(sn.jappo.cohort.domain.Project p) {
            return new ProjectInfo(p.getId(), p.getName(), p.getTagline(), p.getDescription(), p.getSector(), p.getCity(), p.getWebsite(),
                    p.getLogoFileId() != null, p.getVersion());
        }
    }

    public record JourneyItem(ProjectInfo project, CohortRef cohort, Ref program, Ref nextProgram, EnrollmentResponse enrollment,
                              List<StepProgress> steps, List<TrackingService.PathItem> path, boolean canEditProject) {
        public static JourneyItem of(TrackingService.Journey j, Map<UUID, People.Person> names, LocalDate today, boolean canEditProject,
                                     Map<UUID, ResourceRef> refs) {
            List<StepProgress> steps = j.view().progress().steps().stream().map(s -> new StepProgress(s.step().getId(), s.step().getTitle(),
                    s.required(), s.done(), s.activities().stream().map(a -> new ActivityProgress(a.activity().getId(),
                    a.activity().getTitle(), a.activity().getDescription(), a.activity().getKind(), a.activity().isRequired(),
                    a.activity().getDeliverableFormat(), a.dueDate(), a.state(), a.completedAt(), a.deliverable(), a.versionCount(),
                    ResourceRef.sorted(a.activity().resourceIds(), refs), a.activity().getOrigin()))
                    .toList())).toList();
            Cohort c = j.cohort();
            return new JourneyItem(ProjectInfo.of(j.project()),
                    new CohortRef(c.getId(), c.getName(), c.getStartDate(), c.getPlannedEndDate(), c.status(today),
                            PersonResponse.of(c.facilitatorIds(), names)),
                    new Ref(j.program().getId(), j.program().getTitle()),
                    j.nextProgram() == null ? null : new Ref(j.nextProgram().getId(), j.nextProgram().getTitle()),
                    EnrollmentResponse.of(j.view(), names), steps, j.path(), canEditProject);
        }
    }

    /** Ressources jointes aux activités d'un parcours, pour les résoudre en une fois. */
    public static java.util.Set<UUID> resourceIds(TrackingService.Journey j) {
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        j.view().progress().steps().forEach(s -> s.activities().forEach(a -> ids.addAll(a.activity().resourceIds())));
        return ids;
    }

    public record CohortRef(UUID id, String name, LocalDate startDate, LocalDate plannedEndDate, Cohort.Status status,
                            List<PersonResponse> facilitators) {
    }
}
