package sn.jappo.report.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.report.app.ReportExport;
import sn.jappo.report.app.ReportService;
import sn.jappo.report.app.ReportService.Report;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Rapports et exports pour les bailleurs (docs/api.md, § 8.14). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class ReportController {

    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    public record CohortRef(UUID id, String name, LocalDate startDate, LocalDate plannedEndDate, List<String> facilitators) {
    }

    public record ProjectResponse(UUID enrollmentId, String cohortName, String projectName, String sector, String city, List<String> holders,
                                  Enrollment.Status status, LocalDate startedOn, LocalDate endedOn, String outcomeReason, int progress,
                                  int done, int required, String currentStep, int lateActivities, int deliverablesExpected,
                                  int deliverablesSubmitted, int deliverablesApproved, int meetingsInvited, int meetingsAttended) {
    }

    public record MeetingResponse(UUID meetingId, String cohortName, String title, Instant startsAt, int durationMinutes, Meeting.Mode mode,
                                  String projectName, String host, int invited, int present, Integer attendanceRate) {
    }

    public record ReportResponse(String title, UUID programId, String programTitle, List<CohortRef> cohorts, LocalDate periodStart,
                                 LocalDate periodEnd, ReportService.Summary summary, List<ProjectResponse> projects,
                                 List<MeetingResponse> meetings, List<ReportService.StepRow> steps, Instant generatedAt) {
    }

    private final ReportService reports;

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    @Operation(summary = "Rapport d'une cohorte", description = "Synthèse (projets, issues, avancement, livrables, séances, présence), "
            + "projets, séances tenues, avancement par étape. L'admin, et les coachs de la cohorte.")
    @Authorize(Action.REPORT_VIEW)
    @GetMapping("/cohorts/{cohortId}/report")
    public ReportResponse cohort(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        return response(reports.cohort(CurrentMember.require(), cohortId));
    }

    @Operation(summary = "Exporter le rapport d'une cohorte", description = "`format=xlsx` (classeur : Synthèse, Projets, Séances, Étapes) "
            + "ou `csv` (les projets, séparateur « ; », UTF-8 avec BOM).")
    @Authorize(Action.REPORT_VIEW)
    @GetMapping("/cohorts/{cohortId}/report/export")
    public ResponseEntity<byte[]> exportCohort(@PathVariable UUID orgId, @PathVariable UUID cohortId,
                                               @RequestParam(defaultValue = "xlsx") String format) {
        return file(reports.cohort(CurrentMember.require(), cohortId), format);
    }

    @Operation(summary = "Rapport d'un programme", description = "Toutes ses cohortes (un coach : les siennes).")
    @Authorize(Action.REPORT_VIEW)
    @GetMapping("/programs/{programId}/report")
    public ReportResponse program(@PathVariable UUID orgId, @PathVariable UUID programId) {
        return response(reports.program(CurrentMember.require(), programId));
    }

    @Operation(summary = "Exporter le rapport d'un programme", description = "Comme pour une cohorte, avec une colonne Cohorte.")
    @Authorize(Action.REPORT_VIEW)
    @GetMapping("/programs/{programId}/report/export")
    public ResponseEntity<byte[]> exportProgram(@PathVariable UUID orgId, @PathVariable UUID programId,
                                                @RequestParam(defaultValue = "xlsx") String format) {
        return file(reports.program(CurrentMember.require(), programId), format);
    }

    private static ResponseEntity<byte[]> file(Report report, String format) {
        LocalDate today = report.generatedAt().atZone(report.zone()).toLocalDate();
        byte[] body;
        MediaType type;
        String extension;
        switch (format) {
            case "xlsx" -> {
                body = ReportExport.xlsx(report);
                type = XLSX;
                extension = "xlsx";
            }
            case "csv" -> {
                body = ReportExport.csv(report);
                type = new MediaType("text", "csv", StandardCharsets.UTF_8);
                extension = "csv";
            }
            default -> throw ApiException.invalid("format", "FORMAT", "Format attendu : xlsx ou csv.");
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(ReportExport.fileName(report, today, extension), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body);
    }

    private static ReportResponse response(Report r) {
        return new ReportResponse(r.title(), r.program().getId(), r.program().getTitle(),
                r.cohorts().stream().map(c -> new CohortRef(c.getId(), c.getName(), c.getStartDate(), c.getPlannedEndDate(),
                        r.facilitators().getOrDefault(c.getId(), List.of()))).toList(),
                r.periodStart(), r.periodEnd(), r.summary(),
                r.projects().stream().map(p -> new ProjectResponse(p.enrollmentId(), p.cohortName(), p.projectName(), p.sector(), p.city(),
                        p.holders(), p.status(), p.startedOn(), p.endedOn(), p.outcomeReason(), p.progress(), p.done(), p.required(),
                        p.currentStep(), p.lateActivities(), p.deliverablesExpected(), p.deliverablesSubmitted(), p.deliverablesApproved(),
                        p.meetingsInvited(), p.meetingsAttended())).toList(),
                r.meetings().stream().map(m -> new MeetingResponse(m.meetingId(), m.cohortName(), m.title(), m.startsAt(), m.durationMinutes(),
                        m.mode(), m.projectName(), m.host(), m.invited(), m.present(), m.attendanceRate())).toList(),
                r.steps(), r.generatedAt());
    }
}
