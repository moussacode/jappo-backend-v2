package sn.jappo.cohort.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.api.dto.CohortDtos.CloseRequest;
import sn.jappo.cohort.api.dto.CohortDtos.CohortActivityResponse;
import sn.jappo.cohort.api.dto.CohortDtos.CohortContentResponse;
import sn.jappo.cohort.api.dto.CohortDtos.CohortResponse;
import sn.jappo.cohort.api.dto.CohortDtos.DashboardResponse;
import sn.jappo.cohort.api.dto.CohortDtos.DueDateRequest;
import sn.jappo.cohort.api.dto.CohortDtos.EnrollmentResponse;
import sn.jappo.cohort.api.dto.CohortDtos.FacilitatorsRequest;
import sn.jappo.cohort.api.dto.CohortDtos.HomeResponse;
import sn.jappo.cohort.api.dto.CohortDtos.LaunchRequest;
import sn.jappo.cohort.api.dto.CohortDtos.OutcomeRequest;
import sn.jappo.cohort.api.dto.CohortDtos.ProgramRef;
import sn.jappo.cohort.api.dto.CohortDtos.UpdateRequest;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.TrackingService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import sn.jappo.shared.web.Items;

/** Cohortes (docs/api.md, § 8.4) et tableau de bord d'un programme (§ 8.3). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class CohortController {

    private final CohortService cohorts;
    private final TrackingService tracking;
    private final People people;
    private final sn.jappo.resource.app.ResourceService resources;

    public CohortController(CohortService cohorts, TrackingService tracking, People people, sn.jappo.resource.app.ResourceService resources) {
        this.resources = resources;
        this.cohorts = cohorts;
        this.tracking = tracking;
        this.people = people;
    }

    @Operation(summary = "Cohortes", description = "Admin : toutes ; coach : les siennes. Filtres programId, status.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping("/cohorts")
    public Items<CohortResponse> list(@PathVariable UUID orgId, @RequestParam(required = false) UUID programId,
                                                  @RequestParam(required = false) Cohort.Status status) {
        return new Items<>(responses(cohorts.list(CurrentMember.require(), programId, status)));
    }

    @Operation(summary = "Lancer une cohorte", description = "Nom, dates, coachs ; la cohorte reçoit une copie du contenu du programme.")
    @Authorize(Action.COHORT_MANAGE)
    @PostMapping("/programs/{programId}/cohorts")
    public ResponseEntity<CohortResponse> launch(@PathVariable UUID orgId, @PathVariable UUID programId,
                                                 @Valid @RequestBody LaunchRequest body) {
        Cohort cohort = cohorts.launch(CurrentMember.require(), programId, body.name(), body.startDate(), body.plannedEndDate(),
                body.facilitatorIds());
        return ResponseEntity.status(201).body(response(cohort));
    }

    @Operation(summary = "Une cohorte")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping("/cohorts/{cohortId}")
    public CohortResponse get(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        return response(cohorts.get(CurrentMember.require(), cohortId));
    }

    @Operation(summary = "Modifier une cohorte", description = "Nom et dates ; les échéances non ajustées suivent la date de début. Exige la version.")
    @Authorize(Action.COHORT_MANAGE)
    @PatchMapping("/cohorts/{cohortId}")
    public CohortResponse update(@PathVariable UUID orgId, @PathVariable UUID cohortId, @Valid @RequestBody UpdateRequest body) {
        return response(cohorts.update(CurrentMember.require(), cohortId, body.version(), body.name(), body.startDate(), body.plannedEndDate()));
    }

    @Operation(summary = "Coachs de la cohorte")
    @Authorize(Action.COHORT_MANAGE)
    @PutMapping("/cohorts/{cohortId}/facilitators")
    public CohortResponse facilitators(@PathVariable UUID orgId, @PathVariable UUID cohortId, @Valid @RequestBody FacilitatorsRequest body) {
        return response(cohorts.replaceFacilitators(CurrentMember.require(), cohortId, body.facilitatorIds()));
    }

    @Operation(summary = "Supprimer une cohorte", description = "Seulement sans projet ni invitation ; sinon 409 HAS_HISTORY (la clore).")
    @Authorize(Action.COHORT_MANAGE)
    @DeleteMapping("/cohorts/{cohortId}")
    public ResponseEntity<Void> delete(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        cohorts.delete(CurrentMember.require(), cohortId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Clore une cohorte", description = "Une issue par participation en cours : COMPLETED, ON_HOLD, DROPPED ou PROMOTE (targetCohortId).")
    @Authorize(Action.COHORT_MANAGE)
    @PostMapping("/cohorts/{cohortId}/close")
    public CohortResponse close(@PathVariable UUID orgId, @PathVariable UUID cohortId, @Valid @RequestBody CloseRequest body) {
        return response(cohorts.close(CurrentMember.require(), cohortId, body.outcomes().stream().map(OutcomeRequest::choice).toList()));
    }

    @Operation(summary = "Contenu de la cohorte", description = "Étapes et activités avec leurs échéances effectives.")
    @Authorize(Action.PROGRESS_TRACK)
    @GetMapping("/cohorts/{cohortId}/content")
    public CohortContentResponse content(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        var c = tracking.content(CurrentMember.require(), cohortId);
        java.util.Set<UUID> attached = new HashSet<>();
        c.activities().forEach(a -> attached.addAll(a.resourceIds()));
        return CohortContentResponse.of(c, resources.refs(attached));
    }

    @Operation(summary = "Projets de la cohorte", description = "Progression, étape en cours, retards.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping("/cohorts/{cohortId}/enrollments")
    public Items<EnrollmentResponse> enrollments(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        List<TrackingService.EnrollmentView> views = tracking.enrollments(CurrentMember.require(), cohortId);
        Set<UUID> ids = new HashSet<>();
        views.forEach(v -> ids.addAll(v.project().holderIds()));
        Map<UUID, People.Person> names = people.of(ids);
        return new Items<>(views.stream().map(v -> EnrollmentResponse.of(v, names)).toList());
    }

    @Operation(summary = "Effet des seuils d'alerte", description = "Admin. Jours passés dans l'étape par chaque projet en cours, et "
            + "jours d'attente de chaque livrable rendu sans retour (cohortes en cours) : l'écran Paramètres compte ce que "
            + "des seuils donnés signaleraient aujourd'hui.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping("/alert-preview")
    public TrackingService.AlertPreview alertPreview(@PathVariable UUID orgId) {
        return tracking.alertPreview();
    }

    @Operation(summary = "Ajuster une échéance", description = "Date propre à la cohorte ; null pour revenir au début + N jours.")
    @Authorize(Action.COHORT_PLAN)
    @PatchMapping("/cohort-activities/{activityId}")
    public CohortActivityResponse dueDate(@PathVariable UUID orgId, @PathVariable UUID activityId, @Valid @RequestBody DueDateRequest body) {
        var activity = cohorts.overrideDueDate(CurrentMember.require(), activityId, body.dueDateOverride());
        return CohortActivityResponse.of(activity, cohorts.get(CurrentMember.require(), activity.getCohortId()).getStartDate(),
                resources.refs(activity.resourceIds()));
    }

    public record ResourcesRequest(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(max = 50) List<UUID> resourceIds) {
    }

    @Operation(summary = "Ressources d'une activité de la cohorte", description = "Remplace les ressources jointes. Admin, coachs de "
            + "la cohorte. La copie faite au lancement est propre à la cohorte : le programme n'est pas touché.")
    @Authorize(Action.RESOURCE_MANAGE)
    @PutMapping("/cohort-activities/{activityId}/resources")
    public CohortActivityResponse resources(@PathVariable UUID orgId, @PathVariable UUID activityId, @Valid @RequestBody ResourcesRequest body) {
        var current = CurrentMember.require();
        var activity = cohorts.attachResources(current, activityId, body.resourceIds());
        return CohortActivityResponse.of(activity, cohorts.get(current, activity.getCohortId()).getStartDate(),
                resources.refs(activity.resourceIds()));
    }

    @Operation(summary = "Tableau de bord du programme", description = "Cohortes, répartition des projets par étape, alertes ; filtre cohortId.")
    @Authorize(Action.PROGRAM_VIEW)
    @GetMapping("/programs/{programId}/dashboard")
    public DashboardResponse dashboard(@PathVariable UUID orgId, @PathVariable UUID programId,
                                       @RequestParam(required = false) UUID cohortId) {
        TrackingService.Dashboard d = tracking.dashboard(CurrentMember.require(), programId, cohortId);
        Set<UUID> ids = new HashSet<>();
        d.cohorts().forEach(s -> ids.addAll(s.cohort().facilitatorIds()));
        Map<UUID, People.Person> names = people.of(ids);
        LocalDate today = cohorts.today();
        return new DashboardResponse(programId, d.cohorts().stream().map(s -> CohortResponse.of(s, names, today)).toList(),
                d.distribution(), d.finished(), d.alerts());
    }

    @Operation(summary = "Accueil", description = "Dans tous les programmes visibles : alertes (à relire, retards, blocages), "
            + "cohortes en cours et à venir, séances et ateliers des 14 prochains jours. Admin : tout ; coach : ses cohortes.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping("/home")
    public HomeResponse home(@PathVariable UUID orgId) {
        TrackingService.Home h = tracking.home(CurrentMember.require());
        Set<UUID> ids = new HashSet<>();
        h.cohorts().forEach(s -> ids.addAll(s.cohort().facilitatorIds()));
        Map<UUID, People.Person> names = people.of(ids);
        LocalDate today = cohorts.today();
        return new HomeResponse(
                h.programTitles().entrySet().stream().map(e -> new ProgramRef(e.getKey(), e.getValue())).toList(),
                h.cohorts().stream().map(s -> CohortResponse.of(s, names, today)).toList(),
                h.alerts(), h.upcoming(), h.activeProjects(), h.finishedProjects());
    }

    private CohortResponse response(Cohort cohort) {
        return responses(List.of(cohort)).getFirst();
    }

    private List<CohortResponse> responses(List<Cohort> list) {
        Set<UUID> ids = new HashSet<>();
        list.forEach(c -> ids.addAll(c.facilitatorIds()));
        Map<UUID, People.Person> names = people.of(ids);
        LocalDate today = cohorts.today();
        return tracking.summaries(list).stream().map(s -> CohortResponse.of(s, names, today)).toList();
    }
}
