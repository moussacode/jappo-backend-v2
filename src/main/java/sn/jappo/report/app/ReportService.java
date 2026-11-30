package sn.jappo.report.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.Progress;
import sn.jappo.cohort.app.TrackingService;
import sn.jappo.cohort.app.TrackingService.EnrollmentView;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.meeting.app.MeetingService;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Rapports pour les bailleurs (docs/api.md, § 8.14) : ce qu'une cohorte, ou tout un programme, a
 * produit. Synthèse (projets suivis, issues, avancement, livrables, séances et présence), une ligne
 * par projet, une ligne par séance tenue, l'avancement par étape. Calculé à la demande sur les
 * données de suivi ; l'admin voit tout, un coach ses cohortes.
 */
@Service
public class ReportService {

    /** Ce que la structure a fait sur le périmètre : les chiffres clés. */
    public record Summary(int projects, int inProgress, int completed, int promoted, int onHold, int dropped, Integer averageProgress,
                          int lateProjects, int deliverablesExpected, int deliverablesSubmitted, int deliverablesApproved,
                          int meetingsHeld, int meetingHours, Integer attendanceRate) {
    }

    /** Un projet suivi : ses porteurs, son issue, son avancement, ses livrables, sa présence aux séances. */
    public record ProjectRow(UUID enrollmentId, String cohortName, String projectName, String sector, String city, List<String> holders,
                             Enrollment.Status status, LocalDate startedOn, LocalDate endedOn, String outcomeReason, int progress,
                             int done, int required, String currentStep, int lateActivities, int deliverablesExpected,
                             int deliverablesSubmitted, int deliverablesApproved, int meetingsInvited, int meetingsAttended) {
    }

    /** Une séance tenue : qui était attendu, qui est venu. */
    public record MeetingRow(UUID meetingId, String cohortName, String title, Instant startsAt, int durationMinutes, Meeting.Mode mode,
                             String projectName, String host, int invited, int present, Integer attendanceRate) {
    }

    /** Une étape du parcours : combien de projets en cours y sont, combien l'ont franchie. */
    public record StepRow(String title, int current, int passed) {
    }

    public record Report(String title, Program program, List<Cohort> cohorts, Map<UUID, List<String>> facilitators,
                         LocalDate periodStart, LocalDate periodEnd, Summary summary, List<ProjectRow> projects,
                         List<MeetingRow> meetings, List<StepRow> steps, Instant generatedAt, ZoneId zone) {
    }

    private final CohortService cohortService;
    private final TrackingService tracking;
    private final MeetingService meetings;
    private final ProgramRepository programs;
    private final People people;
    private final Clock clock;

    public ReportService(CohortService cohortService, TrackingService tracking, MeetingService meetings, ProgramRepository programs,
                         People people, Clock clock) {
        this.cohortService = cohortService;
        this.tracking = tracking;
        this.meetings = meetings;
        this.programs = programs;
        this.people = people;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Report cohort(CurrentMember current, UUID cohortId) {
        Cohort cohort = cohortService.get(current, cohortId);
        Program program = programs.findById(cohort.getProgramId()).orElseThrow(ApiException::notFound);
        return build(current, cohort.getName(), program, List.of(cohort));
    }

    /** Tout un programme : ses cohortes visibles (un coach : les siennes). */
    @Transactional(readOnly = true)
    public Report program(CurrentMember current, UUID programId) {
        Program program = programs.findById(programId).filter(p -> !p.isDeleted()).orElseThrow(ApiException::notFound);
        List<Cohort> cohorts = cohortService.list(current, programId, null).stream()
                .sorted(Comparator.comparing(Cohort::getStartDate)).toList();
        return build(current, program.getTitle(), program, cohorts);
    }

    private Report build(CurrentMember current, String title, Program program, List<Cohort> cohorts) {
        ZoneId zone = cohortService.zone();
        LocalDate today = cohortService.today();
        Instant now = clock.instant();

        // Projets, avec leur progression calculée
        Map<UUID, List<EnrollmentView>> views = new LinkedHashMap<>();
        for (Cohort c : cohorts) views.put(c.getId(), tracking.enrollments(current, c.getId()));

        // Séances tenues de chaque cohorte (ni annulées, ni à venir)
        Map<UUID, List<MeetingService.View>> held = new LinkedHashMap<>();
        for (Cohort c : cohorts) {
            Instant from = c.getStartDate().minusDays(1).atStartOfDay(zone).toInstant();
            held.put(c.getId(), meetings.list(current, from, now.plusSeconds(1), c.getId(), null).stream()
                    .filter(v -> v.meeting().getCancelledAt() == null && !v.meeting().getStartsAt().isAfter(now))
                    .filter(v -> v.meeting().getKind() != Meeting.Kind.LINK)
                    .toList());
        }

        // Noms : porteurs et coachs
        Set<UUID> memberIds = new HashSet<>();
        views.values().forEach(list -> list.forEach(v -> memberIds.addAll(v.project().holderIds())));
        cohorts.forEach(c -> memberIds.addAll(c.facilitatorIds()));
        held.values().forEach(list -> list.forEach(v -> memberIds.add(v.meeting().getHostMemberId())));
        Map<UUID, People.Person> names = people.of(memberIds);

        List<ProjectRow> projectRows = new ArrayList<>();
        List<MeetingRow> meetingRows = new ArrayList<>();
        Map<String, int[]> stepCounts = new LinkedHashMap<>();
        int progressSum = 0, progressCount = 0, late = 0, expected = 0, submitted = 0, approved = 0;
        int invitedTotal = 0, presentTotal = 0, minutes = 0;

        for (Cohort c : cohorts) {
            List<MeetingService.View> cohortMeetings = held.get(c.getId());
            for (EnrollmentView v : views.get(c.getId())) {
                Progress.Result p = v.progress();
                Enrollment e = v.enrollment();
                int dExpected = 0, dSubmitted = 0, dApproved = 0;
                for (Progress.StepStatus step : p.steps()) {
                    for (Progress.ActivityStatus a : step.activities()) {
                        if (a.deliverable() == null) continue;
                        dExpected++;
                        if (a.deliverable() != DeliverableStatus.TO_SUBMIT) dSubmitted++;
                        if (a.deliverable() == DeliverableStatus.APPROVED) dApproved++;
                    }
                    int[] counts = stepCounts.computeIfAbsent(step.step().getTitle(), k -> new int[2]);
                    if (e.isActive() && Objects.equals(p.currentStep() == null ? null : p.currentStep().getId(), step.step().getId())) counts[0]++;
                    if (step.complete()) counts[1]++;
                }
                Set<UUID> holders = v.project().holderIds();
                int invited = 0, attended = 0;
                for (MeetingService.View m : cohortMeetings) {
                    boolean concerned = m.attendees().stream().anyMatch(a -> holders.contains(a.memberId()));
                    if (!concerned) continue;
                    invited++;
                    if (m.attendees().stream().anyMatch(a -> holders.contains(a.memberId()) && a.attendedAt() != null)) attended++;
                }
                projectRows.add(new ProjectRow(e.getId(), c.getName(), v.project().getName(), v.project().getSector(), v.project().getCity(),
                        holders.stream().map(names::get).filter(Objects::nonNull).map(ReportService::fullName).sorted().toList(),
                        e.status(), e.getStartedAt().atZone(zone).toLocalDate(),
                        e.getEndedAt() == null ? null : e.getEndedAt().atZone(zone).toLocalDate(), e.getOutcomeReason(),
                        p.percent(), p.done(), p.required(), p.currentStep() == null ? null : p.currentStep().getTitle(), p.lateCount(),
                        dExpected, dSubmitted, dApproved, invited, attended));
                if (e.isActive()) {
                    progressSum += p.percent();
                    progressCount++;
                    if (p.lateCount() > 0) late++;
                }
                expected += dExpected;
                submitted += dSubmitted;
                approved += dApproved;
            }
            for (MeetingService.View m : cohortMeetings) {
                Meeting meeting = m.meeting();
                int invited = m.attendees().size();
                int present = (int) m.attendees().stream().filter(a -> a.attendedAt() != null).count();
                People.Person host = names.get(meeting.getHostMemberId());
                meetingRows.add(new MeetingRow(meeting.getId(), c.getName(), meeting.getTitle(), meeting.getStartsAt(),
                        meeting.getDurationMinutes(), meeting.getMode(), m.projectName(), host == null ? null : fullName(host),
                        invited, present, invited == 0 ? null : Math.round(present * 100f / invited)));
                invitedTotal += invited;
                presentTotal += present;
                minutes += meeting.getDurationMinutes();
            }
        }
        projectRows.sort(Comparator.comparing(ProjectRow::cohortName).thenComparing(ProjectRow::projectName, String.CASE_INSENSITIVE_ORDER));
        meetingRows.sort(Comparator.comparing(MeetingRow::startsAt));

        Map<Enrollment.Status, Long> byStatus = projectRows.stream().collect(Collectors.groupingBy(ProjectRow::status, Collectors.counting()));
        Summary summary = new Summary(projectRows.size(), count(byStatus, Enrollment.Status.IN_PROGRESS), count(byStatus, Enrollment.Status.COMPLETED),
                count(byStatus, Enrollment.Status.PROMOTED), count(byStatus, Enrollment.Status.ON_HOLD), count(byStatus, Enrollment.Status.DROPPED),
                progressCount == 0 ? null : Math.round(progressSum / (float) progressCount), late, expected, submitted, approved,
                meetingRows.size(), Math.round(minutes / 60f), invitedTotal == 0 ? null : Math.round(presentTotal * 100f / invitedTotal));

        Map<UUID, List<String>> facilitators = new LinkedHashMap<>();
        cohorts.forEach(c -> facilitators.put(c.getId(), c.facilitatorIds().stream().map(names::get).filter(Objects::nonNull)
                .map(ReportService::fullName).sorted().toList()));
        LocalDate start = cohorts.stream().map(Cohort::getStartDate).min(Comparator.naturalOrder()).orElse(today);
        LocalDate end = cohorts.stream().map(c -> c.getClosedAt() != null ? c.getClosedAt().atZone(zone).toLocalDate() : c.getPlannedEndDate())
                .max(Comparator.naturalOrder()).orElse(today);
        List<StepRow> stepRows = stepCounts.entrySet().stream().map(s -> new StepRow(s.getKey(), s.getValue()[0], s.getValue()[1])).toList();
        return new Report(title, program, cohorts, facilitators, start, end, summary, projectRows, meetingRows, stepRows, now, zone);
    }

    private static int count(Map<Enrollment.Status, Long> byStatus, Enrollment.Status status) {
        return byStatus.getOrDefault(status, 0L).intValue();
    }

    private static String fullName(People.Person p) {
        return (p.firstName() + " " + p.lastName()).strip();
    }

}
