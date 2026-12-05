package sn.jappo.cohort.api;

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
import sn.jappo.cohort.api.dto.CohortDtos.PersonResponse;
import sn.jappo.cohort.api.dto.CohortDtos.ProgramRef;
import sn.jappo.cohort.api.dto.CohortDtos.StepRef;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.ProjectListService.Row;
import sn.jappo.cohort.app.ProjectListService;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.web.PageResponse.PageInfo;
import sn.jappo.shared.web.PageResponse;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import sn.jappo.shared.i18n.Messages;

/** Écran Projets : liste filtrée, triée, paginée, et export CSV (docs/api.md, § 8.5). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/projects")
public class ProjectListController {

    public record CohortRef(UUID id, String name) {
    }

    public record ProjectRow(UUID id, UUID enrollmentId, String name, String tagline, boolean hasLogo, int version, List<PersonResponse> holders,
                             ProgramRef program, CohortRef cohort, StepRef currentStep, int progress, Enrollment.Status status,
                             int lateCount, int pendingReviewCount, long daysInStep, boolean stalled, Instant lastActivityAt,
                             List<PersonResponse> coaches) {
        static ProjectRow of(Row r) {
            boolean active = r.active();
            var step = r.progress().currentStep();
            return new ProjectRow(r.project().getId(), r.enrollment().getId(), r.project().getName(), r.project().getTagline(),
                    r.project().getLogoFileId() != null, r.project().getVersion(), persons(r.holders()), new ProgramRef(r.program().getId(), r.program().getTitle()),
                    new CohortRef(r.cohort().getId(), r.cohort().getName()),
                    active && step != null ? new StepRef(step.getId(), step.getTitle()) : null,
                    r.progress().percent(), r.status(), active ? r.progress().lateCount() : 0, active ? r.progress().toReview() : 0,
                    active ? r.progress().daysInStep() : 0, r.stalled(), r.lastActivityAt(), persons(r.coaches()));
        }
    }

    public record ListResponse(List<ProjectRow> items, PageInfo page, ProjectListService.Counts counts) {
    }

    /** Colonnes exportables, dans l'ordre de l'écran : clé → (en-tête, valeur). */
    private record Column(String header, Function<Row, String> value) {
    }

    private final ProjectListService service;
    private final CohortService cohorts;

    public ProjectListController(ProjectListService service, CohortService cohorts) {
        this.service = service;
        this.cohorts = cohorts;
    }

    @Operation(summary = "Projets", description = "Admin : tous ; coach : ceux de ses cohortes. Chaque projet avec sa participation la plus "
            + "récente parmi les cohortes retenues. Tri : name, program, cohort, progress, currentStep, status, lateCount, "
            + "pendingReviewCount, daysInStep, lastActivityAt. `counts` : nombre de projets par vue, avant les filtres de statut.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping
    public ListResponse list(@PathVariable UUID orgId,
                             @RequestParam(required = false) UUID programId,
                             @RequestParam(required = false) UUID cohortId,
                             @RequestParam(required = false) Set<Enrollment.Status> status,
                             @RequestParam(defaultValue = "false") boolean late,
                             @RequestParam(defaultValue = "false") boolean stalled,
                             @RequestParam(required = false) String q,
                             @RequestParam(required = false) Integer page,
                             @RequestParam(required = false) Integer size,
                             @RequestParam(required = false) List<String> sort) {
        int number = page == null ? 0 : page;
        int pageSize = size == null ? PageResponse.DEFAULT_SIZE : size;
        if (number < 0 || pageSize < 1 || pageSize > PageResponse.MAX_SIZE) {
            throw ApiException.invalid("size", "PAGE_RANGE", "error.page.range", "max", PageResponse.MAX_SIZE);
        }
        ProjectListService.Result result = service.list(CurrentMember.require(),
                new ProjectListService.Filters(programId, cohortId, status == null ? Set.of() : status, late, stalled, q),
                ProjectListService.parseSort(sort));
        int total = result.rows().size();
        List<ProjectRow> items = result.rows().stream().skip((long) number * pageSize).limit(pageSize).map(ProjectRow::of).toList();
        return new ListResponse(items, new PageInfo(number, pageSize, total, (int) Math.ceil(total / (double) pageSize)), result.counts());
    }

    @Operation(summary = "Exporter les projets (CSV)", description = "Mêmes filtres et tri que la liste, toutes les lignes. `columns` : "
            + "colonnes affichées (par défaut celles de l'écran). CSV UTF-8 séparé par des points-virgules, lisible tel quel par Excel.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping("/export.csv")
    public ResponseEntity<byte[]> export(@PathVariable UUID orgId,
                                         @RequestParam(required = false) UUID programId,
                                         @RequestParam(required = false) UUID cohortId,
                                         @RequestParam(required = false) Set<Enrollment.Status> status,
                                         @RequestParam(defaultValue = "false") boolean late,
                                         @RequestParam(defaultValue = "false") boolean stalled,
                                         @RequestParam(required = false) String q,
                                         @RequestParam(required = false) List<String> sort,
                                         @RequestParam(required = false) List<String> columns) {
        ZoneId zone = cohorts.zone();
        Map<String, Column> available = columns(zone);
        List<String> keys = columns == null || columns.isEmpty()
                ? List.of("name", "program", "cohort", "currentStep", "progress", "status") : columns;
        for (String key : keys) {
            if (!available.containsKey(key)) throw ApiException.invalid("columns", "UNKNOWN_COLUMN", "error.unknownColumn", "column", key);
        }
        ProjectListService.Result result = service.list(CurrentMember.require(),
                new ProjectListService.Filters(programId, cohortId, status == null ? Set.of() : status, late, stalled, q),
                ProjectListService.parseSort(sort));

        StringBuilder csv = new StringBuilder("﻿"); // BOM : Excel reconnaît l'UTF-8 (accents)
        csv.append(keys.stream().map(k -> cell(Messages.t(available.get(k).header()))).collect(Collectors.joining(";"))).append("\r\n");
        for (Row row : result.rows()) {
            csv.append(keys.stream().map(k -> cell(available.get(k).value().apply(row))).collect(Collectors.joining(";"))).append("\r\n");
        }
        String filename = Messages.t("export.projects.filename") + "-" + LocalDate.now(zone) + ".csv";
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, Column> columns(ZoneId zone) {
        Map<String, Column> c = new LinkedHashMap<>();
        c.put("name", new Column("export.projects.name", r -> r.project().getName()));
        c.put("holders", new Column("export.projects.holders", r -> names(r.holders())));
        c.put("program", new Column("export.projects.program", r -> r.program().getTitle()));
        c.put("cohort", new Column("export.projects.cohort", r -> r.cohort().getName()));
        c.put("currentStep", new Column("export.projects.currentStep", r -> !r.active() ? "" : r.progress().currentStep() == null ? Messages.t("export.projects.finished") : r.progress().currentStep().getTitle()));
        c.put("progress", new Column("export.projects.progress", r -> String.valueOf(r.progress().percent())));
        c.put("status", new Column("export.projects.status", r -> statusLabel(r.status())));
        c.put("lateCount", new Column("export.projects.lateCount", r -> String.valueOf(r.active() ? r.progress().lateCount() : 0)));
        c.put("pendingReviewCount", new Column("export.projects.pendingReviewCount", r -> String.valueOf(r.active() ? r.progress().toReview() : 0)));
        c.put("daysInStep", new Column("export.projects.daysInStep", r -> r.active() && !r.progress().finished() ? String.valueOf(r.progress().daysInStep()) : ""));
        c.put("lastActivityAt", new Column("export.projects.lastActivityAt", r -> r.lastActivityAt().atZone(zone).toLocalDate().toString()));
        c.put("coaches", new Column("export.projects.coaches", r -> names(r.coaches())));
        return c;
    }

    private static String statusLabel(Enrollment.Status status) {
        return Messages.t(switch (status) {
            case IN_PROGRESS -> "status.enrollment.inProgress";
            case COMPLETED -> "status.enrollment.completed";
            case PROMOTED -> "status.enrollment.promoted";
            case ON_HOLD -> "status.enrollment.onHold";
            case DROPPED -> "status.enrollment.dropped";
        });
    }

    private static String names(List<People.Person> people) {
        return people.stream().map(p -> p.firstName() + " " + p.lastName()).collect(Collectors.joining(", "));
    }

    /**
     * Cellule CSV : guillemets si besoin ; une valeur qui commencerait par = + - @ est préfixée d'une
     * apostrophe, pour qu'un tableur ne l'exécute pas comme une formule.
     */
    static String cell(String value) {
        if (value == null || value.isEmpty()) return "";
        String v = "=+-@\t\r".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        if (v.contains(";") || v.contains("\"") || v.contains("\n") || v.contains("\r")) return "\"" + v.replace("\"", "\"\"") + "\"";
        return v;
    }

    private static List<PersonResponse> persons(List<People.Person> people) {
        return people.stream().map(p -> new PersonResponse(p.memberId(), p.firstName(), p.lastName())).toList();
    }
}
