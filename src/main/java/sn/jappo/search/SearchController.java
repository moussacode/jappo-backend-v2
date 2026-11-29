package sn.jappo.search;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.ProjectListService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.program.domain.Activity;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Recherche globale ⌘K (docs/api.md, § 8.6). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/search")
public class SearchController {

    public static final int DEFAULT_LIMIT = 5;
    public static final int MAX_LIMIT = 20;
    public static final int MAX_QUERY = 100;

    public record ProgramResult(UUID id, String title, boolean archived) {
    }

    public record CohortResult(UUID id, String name, UUID programId, String programTitle, Cohort.Status status) {
    }

    /** {@code holders} : noms des porteurs, pour reconnaître un projet trouvé par l'un d'eux. */
    public record ProjectResult(UUID id, UUID enrollmentId, String name, boolean hasLogo, int version, String holders,
                                String cohortName, String programTitle, Enrollment.Status status) {
    }

    public record MemberResult(UUID id, String firstName, String lastName, String email, MemberRole role) {
    }

    public record ActivityResult(UUID id, String title, Activity.Kind kind, UUID stepId, String stepTitle, UUID programId,
                                 String programTitle) {
    }

    public record ResourceResult(UUID id, String title, sn.jappo.resource.domain.Resource.Kind kind, String url) {
    }

    public record SearchResponse(List<ProgramResult> programs, List<CohortResult> cohorts, List<ProjectResult> projects,
                                 List<MemberResult> members, List<ActivityResult> activities, List<ResourceResult> resources) {
    }

    private final SearchService service;

    public SearchController(SearchService service) {
        this.service = service;
    }

    @Operation(summary = "Recherche globale", description = "Programmes, cohortes, projets (par nom ou porteur), membres (admin) et "
            + "activités des programmes actifs, dans le périmètre de la personne. Sans casse ni accents ; au plus `limit` résultats "
            + "par groupe (5 par défaut, 20 au plus), les plus proches d'abord. Une recherche vide renvoie des groupes vides.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping
    public SearchResponse search(@PathVariable UUID orgId,
                                 @RequestParam(required = false) String q,
                                 @RequestParam(required = false) Integer limit) {
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw ApiException.invalid("limit", "LIMIT_RANGE", "Le nombre de résultats doit être compris entre 1 et " + MAX_LIMIT + ".");
        }
        if (q != null && q.length() > MAX_QUERY) {
            throw ApiException.invalid("q", "QUERY_TOO_LONG", "La recherche ne doit pas dépasser " + MAX_QUERY + " caractères.");
        }
        SearchService.Result r = service.search(CurrentMember.require(), q, size);
        return new SearchResponse(
                r.programs().stream().map(p -> new ProgramResult(p.getId(), p.getTitle(), p.isArchived())).toList(),
                r.cohorts().stream().map(c -> new CohortResult(c.cohort().getId(), c.cohort().getName(), c.program().getId(),
                        c.program().getTitle(), c.status())).toList(),
                r.projects().stream().map(SearchController::project).toList(),
                r.members().stream().map(m -> new MemberResult(m.member().getId(), m.user().getFirstName(), m.user().getLastName(),
                        m.user().getEmail(), m.member().getRole())).toList(),
                r.activities().stream().map(a -> new ActivityResult(a.activity().getId(), a.activity().getTitle(), a.activity().getKind(),
                        a.step().getId(), a.step().getTitle(), a.program().getId(), a.program().getTitle())).toList(),
                r.resources().stream().map(x -> new ResourceResult(x.getId(), x.getTitle(), x.getKind(), x.getUrl())).toList());
    }

    private static ProjectResult project(ProjectListService.Row r) {
        String holders = r.holders().stream().map(People.Person::firstName).collect(Collectors.joining(", "));
        return new ProjectResult(r.project().getId(), r.enrollment().getId(), r.project().getName(), r.project().getLogoFileId() != null,
                r.project().getVersion(), holders, r.cohort().getName(), r.program().getTitle(), r.status());
    }
}
