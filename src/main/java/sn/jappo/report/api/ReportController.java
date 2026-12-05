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
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import sn.jappo.assistant.app.LlmClient;
import sn.jappo.report.app.ReportExport;
import sn.jappo.report.app.ReportNarrative;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import sn.jappo.report.app.ReportService.Report;
import sn.jappo.report.app.ReportService;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Languages;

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

    /** Export avec la synthèse rédigée, relue et modifiée par la personne. */
    public record ExportRequest(@NotBlank @Size(max = 10) String format, @Size(max = 20000) String narrative) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ExecutorService STREAMS = Executors.newVirtualThreadPerTaskExecutor();

    private final ReportService reports;
    private final ReportNarrative narratives;

    public ReportController(ReportService reports, ReportNarrative narratives) {
        this.reports = reports;
        this.narratives = narratives;
    }

    @Operation(summary = "Rédiger la synthèse d'une cohorte", description = "L'assistant écrit quelques paragraphes pour un bailleur, à partir "
            + "des seuls chiffres du rapport. Flux continu : `delta` (texte), puis `done` ou `error`. Rien n'est enregistré.")
    @Authorize(Action.REPORT_VIEW)
    @PostMapping(value = "/cohorts/{cohortId}/report/narrative", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter narrativeCohort(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        return narrate(reports.cohort(CurrentMember.require(), cohortId));
    }

    @Operation(summary = "Rédiger la synthèse d'un programme")
    @Authorize(Action.REPORT_VIEW)
    @PostMapping(value = "/programs/{programId}/report/narrative", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter narrativeProgram(@PathVariable UUID orgId, @PathVariable UUID programId) {
        return narrate(reports.program(CurrentMember.require(), programId));
    }

    @Operation(summary = "Exporter le rapport d'une cohorte avec sa synthèse rédigée", description = "Comme l'export simple ; en Excel, "
            + "la synthèse (`narrative`) devient la première feuille.")
    @Authorize(Action.REPORT_VIEW)
    @PostMapping("/cohorts/{cohortId}/report/export")
    public ResponseEntity<byte[]> exportCohortWith(@PathVariable UUID orgId, @PathVariable UUID cohortId, @Valid @RequestBody ExportRequest body) {
        return file(reports.cohort(CurrentMember.require(), cohortId), body.format(), body.narrative());
    }

    @Operation(summary = "Exporter le rapport d'un programme avec sa synthèse rédigée")
    @Authorize(Action.REPORT_VIEW)
    @PostMapping("/programs/{programId}/report/export")
    public ResponseEntity<byte[]> exportProgramWith(@PathVariable UUID orgId, @PathVariable UUID programId, @Valid @RequestBody ExportRequest body) {
        return file(reports.program(CurrentMember.require(), programId), body.format(), body.narrative());
    }

    /** Le rapport est calculé dans la requête ; la rédaction se fait ensuite, sans base de données. */
    private SseEmitter narrate(Report report) {
        SseEmitter emitter = new SseEmitter(Duration.ofMinutes(3).toMillis());
        String language = Languages.current(); // la rédaction se fait hors de la requête
        STREAMS.execute(() -> {
            try {
                narratives.write(report, language, delta -> send(emitter, "delta", Map.of("text", delta)));
                send(emitter, "done", Map.of());
            } catch (LlmClient.Unavailable e) {
                sendQuietly(emitter, "error", Map.of("message", e.message(language)));
            } catch (UncheckedIOException e) {
                // La personne est partie
            } catch (RuntimeException e) {
                sendQuietly(emitter, "error", Map.of("message", Messages.in(language, "error.report.narrative")));
            }
            emitter.complete();
        });
        return emitter;
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(JSON.writeValueAsString(data), MediaType.TEXT_PLAIN));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sendQuietly(SseEmitter emitter, String event, Object data) {
        try {
            send(emitter, event, data);
        } catch (UncheckedIOException ignored) {
            // La personne est partie
        }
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
        return file(reports.cohort(CurrentMember.require(), cohortId), format, null);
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
        return file(reports.program(CurrentMember.require(), programId), format, null);
    }

    private static ResponseEntity<byte[]> file(Report report, String format, String narrative) {
        LocalDate today = report.generatedAt().atZone(report.zone()).toLocalDate();
        byte[] body;
        MediaType type;
        String extension;
        switch (format) {
            case "xlsx" -> {
                body = ReportExport.xlsx(report, narrative);
                type = XLSX;
                extension = "xlsx";
            }
            case "csv" -> {
                body = ReportExport.csv(report);
                type = new MediaType("text", "csv", StandardCharsets.UTF_8);
                extension = "csv";
            }
            default -> throw ApiException.invalid("format", "FORMAT", "error.report.format");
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
