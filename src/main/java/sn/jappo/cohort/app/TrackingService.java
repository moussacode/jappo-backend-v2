package sn.jappo.cohort.app;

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
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.program.domain.ProgramRepositories.StepRepository;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Suivi : progression des projets d'une cohorte, tableau de bord d'un programme, Mon parcours,
 * et activités marquées faites. Tout se calcule (Progress), rien n'est stocké.
 */
@Service
public class TrackingService {

    /** Participation avec son projet et sa progression calculée. */
    public record EnrollmentView(Enrollment enrollment, Project project, Progress.Result progress) {
    }

    /** Cohorte avec ses compteurs, pour les listes et le tableau de bord. */
    public record CohortSummary(Cohort cohort, Cohort.Status status, int projectCount, Integer averageProgress, int lateCount,
                                int toReviewCount) {
    }

    public record StepDistribution(UUID stepId, String title, int projects) {
    }

    /**
     * Alerte du tableau de bord : LATE (retard), STALLED (bloqué), REVIEW (livrable à relire).
     * `overdue` : un livrable à relire attend depuis plus que le délai de retour de la structure
     * (toujours vrai pour un retard ou un blocage).
     */
    public record Alert(String type, UUID cohortId, String cohortName, UUID enrollmentId, String projectName, String detail, long days,
                        UUID activityId, boolean overdue) {
    }

    /** Seuils de la structure (docs/produit.md, § 6.9). */
    record Thresholds(int stalled, int review) {
    }

    /**
     * Ce que les seuils déclencheraient aujourd'hui, pour régler en connaissance de cause : jours
     * passés dans l'étape en cours par chaque projet en cours, et jours d'attente de chaque livrable
     * rendu sans retour. Cohortes en cours de toute la structure.
     */
    public record AlertPreview(List<Integer> daysInStep, List<Integer> reviewWaitingDays) {
    }

    public record Dashboard(Program program, List<CohortSummary> cohorts, List<StepDistribution> distribution, int finished,
                            List<Alert> alerts) {
    }

    public record CohortContent(Cohort cohort, List<CohortStep> steps, List<CohortActivity> activities) {
    }

    /** Séance ou atelier à venir (activité datée d'une cohorte, ou d'un seul projet). */
    public record Upcoming(UUID activityId, String title, Activity.Kind kind, LocalDate date, UUID cohortId, String cohortName,
                           UUID programId, String programTitle, UUID enrollmentId, String projectName) {
    }

    /** Accueil d'un admin ou d'un coach : ce qui demande une action, dans tous ses programmes. */
    public record Home(List<CohortSummary> cohorts, Map<UUID, String> programTitles, List<Alert> alerts, List<Upcoming> upcoming,
                       int activeProjects, int finishedProjects) {
    }

    /** Horizon des séances et ateliers montrés sur l'accueil. */
    static final int UPCOMING_DAYS = 14;

    /** Une participation du chemin du projet : « Pré-incubation ✓ → Incubation (en cours) ». */
    public record PathItem(UUID enrollmentId, UUID programId, String programTitle, UUID cohortId, String cohortName,
                           Enrollment.Status status) {
    }

    public record Journey(Project project, Cohort cohort, Program program, Program nextProgram, EnrollmentView view,
                          List<PathItem> path) {
    }

    private final CohortService cohortService;
    private final CohortRepository cohorts;
    private final CohortStepRepository cohortSteps;
    private final CohortActivityRepository cohortActivities;
    private final ProjectRepository projects;
    private final EnrollmentRepository enrollments;
    private final ProgramRepository programs;
    private final StepRepository steps;
    private final OrganizationRepository organizations;
    private final CohortPolicy policy;
    private final DeliverableStates deliverables;
    private final Clock clock;

    public TrackingService(CohortService cohortService, CohortRepository cohorts, CohortStepRepository cohortSteps,
                           CohortActivityRepository cohortActivities, ProjectRepository projects, EnrollmentRepository enrollments,
                           ProgramRepository programs, StepRepository steps, OrganizationRepository organizations,
                           CohortPolicy policy, DeliverableStates deliverables, Clock clock) {
        this.cohortService = cohortService;
        this.cohorts = cohorts;
        this.cohortSteps = cohortSteps;
        this.cohortActivities = cohortActivities;
        this.projects = projects;
        this.enrollments = enrollments;
        this.programs = programs;
        this.steps = steps;
        this.organizations = organizations;
        this.policy = policy;
        this.deliverables = deliverables;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ cohorte

    @Transactional(readOnly = true)
    public CohortContent content(CurrentMember current, UUID cohortId) {
        Cohort cohort = cohorts.findById(cohortId).orElseThrow(ApiException::notFound);
        if (!policy.canSee(current, cohort) && !participates(current, cohort)) throw ApiException.notFound();
        List<CohortActivity> list = cohortActivities.findAllByCohortIdAndDeletedAtIsNullOrderByPosition(cohortId);
        if (current.is(MemberRole.PARTICIPANT)) {
            Set<UUID> mine = myEnrollmentIds(current, cohortId);
            list = list.stream().filter(a -> a.getOrigin() != CohortActivity.Origin.ENROLLMENT || mine.contains(a.getEnrollmentId())).toList();
        }
        return new CohortContent(cohort, cohortSteps.findAllByCohortIdOrderByPosition(cohortId), list);
    }

    /** Projets de la cohorte, du moins avancé au plus avancé parmi ceux en cours, puis les autres. */
    @Transactional(readOnly = true)
    public List<EnrollmentView> enrollments(CurrentMember current, UUID cohortId) {
        Cohort cohort = cohortService.get(current, cohortId);
        return views(List.of(cohort)).getOrDefault(cohortId, List.of());
    }

    @Transactional(readOnly = true)
    public List<CohortSummary> summaries(List<Cohort> list) {
        Map<UUID, List<EnrollmentView>> views = views(list);
        LocalDate today = cohortService.today();
        return list.stream().map(c -> summary(c, views.getOrDefault(c.getId(), List.of()), today)).toList();
    }

    // ------------------------------------------------------------------ tableau de bord d'un programme

    /**
     * En une réponse (docs/produit.md, § 7.1) : cohortes avec leurs compteurs, répartition des projets
     * en cours par étape, alertes (retards, blocages). Un coach n'y voit que ses cohortes.
     */
    @Transactional(readOnly = true)
    public Dashboard dashboard(CurrentMember current, UUID programId, UUID cohortFilter) {
        Program program = programs.findById(programId).filter(p -> !p.isDeleted()).orElseThrow(ApiException::notFound);
        List<Cohort> visible = cohortService.list(current, programId, null);
        Map<UUID, List<EnrollmentView>> views = views(visible);
        LocalDate today = cohortService.today();
        List<CohortSummary> summaries = visible.stream().map(c -> summary(c, views.getOrDefault(c.getId(), List.of()), today)).toList();

        Thresholds thresholds = thresholds();
        Map<UUID, Integer> byStep = new LinkedHashMap<>();
        int finished = 0;
        List<Alert> alerts = new ArrayList<>();
        for (Cohort cohort : visible) {
            if (cohortFilter != null && !cohort.getId().equals(cohortFilter)) continue;
            if (cohort.status(today) != Cohort.Status.IN_PROGRESS) continue;
            for (EnrollmentView v : views.getOrDefault(cohort.getId(), List.of())) {
                if (!v.enrollment().isActive()) continue;
                Progress.Result p = v.progress();
                if (p.finished()) finished++;
                else byStep.merge(p.currentStep().getSourceStepId(), 1, Integer::sum);
                alerts.addAll(alerts(cohort, v, today, thresholds));
            }
        }
        alerts.sort(Comparator.comparingLong(Alert::days).reversed());
        List<StepDistribution> distribution = steps.findAllByProgramIdAndDeletedAtIsNullOrderByPosition(programId).stream()
                .map((Step s) -> new StepDistribution(s.getId(), s.getTitle(), byStep.getOrDefault(s.getId(), 0)))
                .toList();
        return new Dashboard(program, summaries, distribution, finished, alerts);
    }

    // ------------------------------------------------------------------ accueil

    /**
     * Accueil (docs/produit.md, § 7) : alertes de toutes les cohortes en cours visibles (admin : toutes ;
     * coach : les siennes), cohortes en cours et à venir, séances et ateliers des 14 prochains jours.
     */
    @Transactional(readOnly = true)
    public Home home(CurrentMember current) {
        LocalDate today = cohortService.today();
        Map<UUID, Optional<Program>> found = new HashMap<>();
        List<Cohort> visible = new ArrayList<>();
        for (Cohort cohort : cohortService.list(current, null, null)) {
            if (cohort.status(today) == Cohort.Status.CLOSED) continue;
            Optional<Program> program = found.computeIfAbsent(cohort.getProgramId(),
                    id -> programs.findById(id).filter(p -> !p.isDeleted()));
            if (program.isPresent()) visible.add(cohort);
        }
        Map<UUID, List<EnrollmentView>> views = views(visible);
        // Programme archivé : ses cohortes quittent l'accueil, sauf celles qui ont encore des projets en cours
        // (leurs livrables à relire et leurs retards ne doivent pas disparaître).
        visible.removeIf(c -> found.get(c.getProgramId()).orElseThrow().isArchived()
                && views.getOrDefault(c.getId(), List.of()).stream().noneMatch(v -> v.enrollment().isActive()));
        Thresholds thresholds = thresholds();

        List<Alert> alerts = new ArrayList<>();
        int active = 0;
        int finished = 0;
        for (Cohort cohort : visible) {
            if (cohort.status(today) != Cohort.Status.IN_PROGRESS) continue;
            for (EnrollmentView v : views.getOrDefault(cohort.getId(), List.of())) {
                if (!v.enrollment().isActive()) continue;
                if (v.progress().finished()) finished++;
                else active++;
                alerts.addAll(alerts(cohort, v, today, thresholds));
            }
        }
        // Les livrables à relire d'abord (le coach peut agir tout de suite), puis les plus anciens.
        alerts.sort(Comparator.comparing((Alert a) -> !a.type().equals("REVIEW"))
                .thenComparing(Comparator.comparingLong(Alert::days).reversed()));

        List<Upcoming> upcoming = new ArrayList<>();
        LocalDate horizon = today.plusDays(UPCOMING_DAYS);
        Map<UUID, EnrollmentView> byEnrollment = views.values().stream().flatMap(List::stream)
                .collect(Collectors.toMap(v -> v.enrollment().getId(), Function.identity()));
        Map<UUID, Cohort> cohortsById = visible.stream().collect(Collectors.toMap(Cohort::getId, Function.identity()));
        if (!cohortsById.isEmpty()) {
            for (CohortActivity a : cohortActivities.findAllByCohortIdInAndDeletedAtIsNull(new ArrayList<>(cohortsById.keySet()))) {
                if (a.getKind() != Activity.Kind.SESSION && a.getKind() != Activity.Kind.WORKSHOP) continue;
                Cohort cohort = cohortsById.get(a.getCohortId());
                LocalDate date = a.dueDate(cohort.getStartDate());
                if (date == null || date.isBefore(today) || date.isAfter(horizon)) continue;
                String projectName = null;
                if (a.getEnrollmentId() != null) {
                    EnrollmentView v = byEnrollment.get(a.getEnrollmentId());
                    if (v == null || !v.enrollment().isActive()) continue;
                    projectName = v.project().getName();
                }
                Program program = found.get(cohort.getProgramId()).orElseThrow();
                upcoming.add(new Upcoming(a.getId(), a.getTitle(), a.getKind(), date, cohort.getId(), cohort.getName(),
                        program.getId(), program.getTitle(), a.getEnrollmentId(), projectName));
            }
        }
        upcoming.sort(Comparator.comparing(Upcoming::date).thenComparing(Upcoming::title));

        List<CohortSummary> summaries = visible.stream()
                .map(c -> summary(c, views.getOrDefault(c.getId(), List.of()), today))
                .sorted(Comparator.comparing((CohortSummary c) -> c.status() != Cohort.Status.IN_PROGRESS)
                        .thenComparing(c -> c.cohort().getStartDate()))
                .toList();
        Map<UUID, String> titles = new LinkedHashMap<>();
        found.forEach((id, p) -> p.ifPresent(program -> titles.put(id, program.getTitle())));
        return new Home(summaries, titles, alerts, upcoming, active, finished);
    }

    // ------------------------------------------------------------------ Mon parcours

    /** Les projets de l'entrepreneur, avec leur participation la plus récente et sa progression. */
    @Transactional(readOnly = true)
    public List<Journey> journey(CurrentMember current) {
        List<Project> mine = projects.findAllByHolder(current.memberId());
        if (mine.isEmpty()) return List.of();
        Map<UUID, List<Enrollment>> byProject = enrollments.findAllByProjectIdInOrderByStartedAt(mine.stream().map(Project::getId).toList())
                .stream().collect(Collectors.groupingBy(Enrollment::getProjectId));
        List<Journey> result = new ArrayList<>();
        for (Project project : mine) {
            List<Enrollment> history = byProject.getOrDefault(project.getId(), List.of());
            if (!history.isEmpty()) result.add(build(project, history.getLast(), history));
        }
        return result;
    }

    /**
     * Fiche d'une participation (docs/api.md, § 8.5, GET /enrollments/{id}) : projet, porteurs, chemin,
     * progression étape par étape. Admin, coach de la cohorte, ou porteur du projet ; sinon 404.
     */
    @Transactional(readOnly = true)
    public Journey enrollment(CurrentMember current, UUID enrollmentId) {
        Enrollment enrollment = enrollments.findById(enrollmentId).orElseThrow(ApiException::notFound);
        Cohort cohort = cohorts.findById(enrollment.getCohortId()).orElseThrow(ApiException::notFound);
        Project project = projects.findById(enrollment.getProjectId()).orElseThrow(ApiException::notFound);
        if (!project.isHeldBy(current.memberId()) && !policy.canSee(current, cohort)) throw ApiException.notFound();
        return build(project, enrollment, enrollments.findAllByProjectIdInOrderByStartedAt(List.of(project.getId())));
    }

    /** Fiche d'un projet : sa participation la plus récente. */
    @Transactional(readOnly = true)
    public Journey project(CurrentMember current, UUID projectId) {
        List<Enrollment> history = enrollments.findAllByProjectIdInOrderByStartedAt(List.of(projectId));
        if (history.isEmpty()) throw ApiException.notFound();
        return enrollment(current, history.getLast().getId());
    }

    private Journey build(Project project, Enrollment shown, List<Enrollment> history) {
        Cohort cohort = cohorts.findById(shown.getCohortId()).orElseThrow(ApiException::notFound);
        Program program = programs.findById(cohort.getProgramId()).orElseThrow(ApiException::notFound);
        Program next = program.getNextProgramId() == null ? null : programs.findById(program.getNextProgramId()).orElse(null);
        EnrollmentView view = new EnrollmentView(shown, project, progress(shown, cohort));
        List<PathItem> path = history.stream().map(e -> {
            Cohort c = e.getCohortId().equals(cohort.getId()) ? cohort : cohorts.findById(e.getCohortId()).orElseThrow(ApiException::notFound);
            String title = programs.findById(c.getProgramId()).map(Program::getTitle).orElse("");
            return new PathItem(e.getId(), c.getProgramId(), title, c.getId(), c.getName(), e.status());
        }).toList();
        return new Journey(project, cohort, program, next, view, path);
    }

    // ------------------------------------------------------------------ activités marquées faites

    /** Activité sans livrable : un porteur du projet, un coach de la cohorte ou l'admin la marque faite. */
    @Transactional
    public EnrollmentView setCompleted(CurrentMember current, UUID enrollmentId, UUID cohortActivityId, boolean done) {
        Enrollment enrollment = enrollments.findById(enrollmentId).orElseThrow(ApiException::notFound);
        Cohort cohort = cohorts.findById(enrollment.getCohortId()).orElseThrow(ApiException::notFound);
        Project project = projects.findById(enrollment.getProjectId()).orElseThrow(ApiException::notFound);
        boolean holder = project.isHeldBy(current.memberId());
        if (!holder && !policy.canSee(current, cohort)) throw ApiException.notFound();
        if (!enrollment.isActive()) throw ApiException.conflict("INVALID_TRANSITION", "Cette participation est terminée.");
        CohortActivity activity = cohortActivities.findById(cohortActivityId)
                .filter(a -> a.isLive() && a.getCohortId().equals(cohort.getId()) && a.appliesTo(enrollmentId))
                .orElseThrow(ApiException::notFound);
        if (activity.getDeliverableFormat() != null) {
            throw ApiException.conflict("INVALID_TRANSITION", "Cette activité se termine quand son livrable est validé.");
        }
        if (done) enrollment.complete(activity.getId(), current.memberId(), clock.instant(), current.organizationId());
        else enrollment.uncomplete(activity.getId());
        enrollments.flush();
        return new EnrollmentView(enrollment, project, progress(enrollment, cohort));
    }

    // ------------------------------------------------------------------ interne

    int stalledThreshold() {
        return thresholds().stalled();
    }

    Thresholds thresholds() {
        return organizations.findById(TenantContext.require()).map(o -> new Thresholds(o.getStalledThresholdDays(), o.getReviewDelayDays()))
                .orElse(new Thresholds(21, 5));
    }

    /** Admin : de quoi montrer l'effet des seuils avant de les enregistrer. */
    @Transactional(readOnly = true)
    public AlertPreview alertPreview() {
        LocalDate today = cohortService.today();
        ZoneId zone = cohortService.zone();
        List<Cohort> running = cohorts.findAllByOrderByStartDateDesc().stream()
                .filter(c -> c.status(today) == Cohort.Status.IN_PROGRESS).toList();
        List<Integer> inStep = new ArrayList<>();
        List<Integer> waiting = new ArrayList<>();
        for (List<EnrollmentView> list : views(running).values()) {
            for (EnrollmentView v : list) {
                if (!v.enrollment().isActive()) continue;
                Progress.Result p = v.progress();
                if (!p.finished()) inStep.add((int) p.daysInStep());
                for (Progress.StepStatus s : p.steps()) for (Progress.ActivityStatus a : s.activities()) {
                    if (a.deliverable() == DeliverableStatus.SUBMITTED && a.submittedAt() != null) {
                        waiting.add((int) Math.max(0, ChronoUnit.DAYS.between(a.submittedAt().atZone(zone).toLocalDate(), today)));
                    }
                }
            }
        }
        return new AlertPreview(inStep, waiting);
    }

    /** Alertes d'un projet en cours : activités en retard, livrables rendus sans retour, étape qui n'avance plus. */
    private List<Alert> alerts(Cohort cohort, EnrollmentView v, LocalDate today, Thresholds thresholds) {
        List<Alert> alerts = new ArrayList<>();
        Progress.Result p = v.progress();
        for (Progress.StepStatus s : p.steps()) {
            for (Progress.ActivityStatus a : s.activities()) {
                if (a.state() == Progress.ActivityState.LATE) {
                    alerts.add(new Alert("LATE", cohort.getId(), cohort.getName(), v.enrollment().getId(), v.project().getName(),
                            a.activity().getTitle(), ChronoUnit.DAYS.between(a.dueDate(), today), a.activity().getId(), true));
                } else if (a.deliverable() == DeliverableStatus.SUBMITTED && a.submittedAt() != null) {
                    long waiting = ChronoUnit.DAYS.between(a.submittedAt().atZone(cohortService.zone()).toLocalDate(), today);
                    alerts.add(new Alert("REVIEW", cohort.getId(), cohort.getName(), v.enrollment().getId(), v.project().getName(),
                            a.activity().getTitle(), Math.max(0, waiting), a.activity().getId(), waiting > thresholds.review()));
                }
            }
        }
        if (!p.finished() && p.daysInStep() > thresholds.stalled()) {
            alerts.add(new Alert("STALLED", cohort.getId(), cohort.getName(), v.enrollment().getId(), v.project().getName(),
                    p.currentStep().getTitle(), p.daysInStep(), null, true));
        }
        return alerts;
    }

    Map<UUID, List<EnrollmentView>> views(List<Cohort> list) {
        if (list.isEmpty()) return Map.of();
        List<UUID> ids = list.stream().map(Cohort::getId).toList();
        Map<UUID, Cohort> byId = list.stream().collect(Collectors.toMap(Cohort::getId, Function.identity()));
        Map<UUID, List<CohortStep>> stepsByCohort = cohortSteps.findAllByCohortIdIn(ids).stream().collect(Collectors.groupingBy(CohortStep::getCohortId));
        Map<UUID, List<CohortActivity>> activitiesByCohort = cohortActivities.findAllByCohortIdInAndDeletedAtIsNull(ids).stream()
                .collect(Collectors.groupingBy(CohortActivity::getCohortId));
        List<Enrollment> all = enrollments.findAllByCohortIdIn(ids);
        Map<UUID, Project> projectsById = projects.findAllById(all.stream().map(Enrollment::getProjectId).distinct().toList()).stream()
                .collect(Collectors.toMap(Project::getId, Function.identity()));
        LocalDate today = cohortService.today();
        ZoneId zone = cohortService.zone();
        Map<UUID, Map<UUID, DeliverableStates.State>> states = deliverables.of(all.stream().map(Enrollment::getId).toList());
        Map<UUID, List<EnrollmentView>> result = new LinkedHashMap<>();
        for (Enrollment e : all) {
            Cohort cohort = byId.get(e.getCohortId());
            Progress.Result progress = Progress.of(e, stepsByCohort.getOrDefault(cohort.getId(), List.of()),
                    activitiesByCohort.getOrDefault(cohort.getId(), List.of()), states.getOrDefault(e.getId(), Map.of()),
                    cohort.getStartDate(), today, zone);
            result.computeIfAbsent(cohort.getId(), k -> new ArrayList<>()).add(new EnrollmentView(e, projectsById.get(e.getProjectId()), progress));
        }
        result.values().forEach(v -> v.sort(Comparator
                .comparing((EnrollmentView x) -> !x.enrollment().isActive())
                .thenComparingInt(x -> x.progress().percent())
                .thenComparing(x -> x.project().getName())));
        return result;
    }

    private Progress.Result progress(Enrollment enrollment, Cohort cohort) {
        return Progress.of(enrollment, cohortSteps.findAllByCohortIdOrderByPosition(cohort.getId()),
                cohortActivities.findAllByCohortIdAndDeletedAtIsNullOrderByPosition(cohort.getId()),
                deliverables.of(List.of(enrollment.getId())).getOrDefault(enrollment.getId(), Map.of()),
                cohort.getStartDate(), cohortService.today(), cohortService.zone());
    }

    private static CohortSummary summary(Cohort cohort, List<EnrollmentView> views, LocalDate today) {
        List<EnrollmentView> counted = views.stream()
                .filter(v -> cohort.isClosed() ? v.enrollment().getOutcome() != Enrollment.Outcome.DROPPED : v.enrollment().isActive())
                .toList();
        OptionalDouble average = counted.stream().mapToInt(v -> v.progress().percent()).average();
        int late = views.stream().filter(v -> v.enrollment().isActive()).mapToInt(v -> v.progress().lateCount()).sum();
        int toReview = views.stream().filter(v -> v.enrollment().isActive()).mapToInt(v -> v.progress().toReview()).sum();
        return new CohortSummary(cohort, cohort.status(today), views.size(),
                average.isPresent() ? (int) Math.round(average.getAsDouble()) : null, cohort.status(today) == Cohort.Status.UPCOMING ? 0 : late,
                toReview);
    }

    private boolean participates(CurrentMember current, Cohort cohort) {
        return current.is(MemberRole.PARTICIPANT) && !myEnrollmentIds(current, cohort.getId()).isEmpty();
    }

    private Set<UUID> myEnrollmentIds(CurrentMember current, UUID cohortId) {
        List<UUID> mine = projects.findAllByHolder(current.memberId()).stream().map(Project::getId).toList();
        if (mine.isEmpty()) return Set.of();
        return enrollments.findAllByProjectIdInOrderByStartedAt(mine).stream()
                .filter(e -> e.getCohortId().equals(cohortId)).map(Enrollment::getId).collect(Collectors.toSet());
    }
}
