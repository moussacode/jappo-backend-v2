package sn.jappo.cohort.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.api.dto.CohortDtos.EnrollmentResponse;
import sn.jappo.cohort.api.dto.CohortDtos.JourneyItem;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.TrackingService;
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

/** Mon parcours et activités marquées faites (docs/api.md, § 8.5). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class JourneyController {

    private final TrackingService tracking;
    private final CohortService cohorts;
    private final People people;
    private final sn.jappo.resource.app.ResourceService resources;

    public JourneyController(TrackingService tracking, CohortService cohorts, People people, sn.jappo.resource.app.ResourceService resources) {
        this.resources = resources;
        this.tracking = tracking;
        this.cohorts = cohorts;
        this.people = people;
    }

    @Operation(summary = "Mon parcours", description = "Projets de l'entrepreneur : chemin, progression, étapes et activités.")
    @Authorize(Action.JOURNEY_VIEW)
    @GetMapping("/my-journey")
    public Items<JourneyItem> journey(@PathVariable UUID orgId) {
        List<TrackingService.Journey> items = tracking.journey(CurrentMember.require());
        Set<UUID> ids = new HashSet<>();
        items.forEach(j -> {
            ids.addAll(j.project().holderIds());
            ids.addAll(j.cohort().facilitatorIds());
        });
        Map<UUID, People.Person> names = people.of(ids);
        LocalDate today = cohorts.today();
        Set<UUID> attached = new HashSet<>();
        items.forEach(j -> attached.addAll(sn.jappo.cohort.api.dto.CohortDtos.resourceIds(j)));
        var refs = resources.refs(attached);
        return new Items<>(items.stream().map(j -> JourneyItem.of(j, names, today, true, refs)).toList());
    }

    @Operation(summary = "Une participation", description = "Projet, porteurs, chemin, progression par étape. Admin, coach de la cohorte, porteur.")
    @Authorize(Action.PROGRESS_TRACK)
    @GetMapping("/enrollments/{enrollmentId}")
    public JourneyItem enrollment(@PathVariable UUID orgId, @PathVariable UUID enrollmentId) {
        return item(tracking.enrollment(CurrentMember.require(), enrollmentId));
    }

    @Operation(summary = "Un projet", description = "Sa participation la plus récente, avec son chemin.")
    @Authorize(Action.PROGRESS_TRACK)
    @GetMapping("/projects/{projectId}")
    public JourneyItem project(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        return item(tracking.project(CurrentMember.require(), projectId));
    }

    private JourneyItem item(TrackingService.Journey j) {
        Set<UUID> ids = new HashSet<>(j.project().holderIds());
        ids.addAll(j.cohort().facilitatorIds());
        return JourneyItem.of(j, people.of(ids), cohorts.today(), sn.jappo.cohort.app.ProjectService.canEdit(CurrentMember.require(), j.project()),
                resources.refs(sn.jappo.cohort.api.dto.CohortDtos.resourceIds(j)));
    }

    @Operation(summary = "Marquer une activité faite", description = "Activité sans livrable : porteur, coach de la cohorte ou admin.")
    @Authorize(Action.PROGRESS_TRACK)
    @PutMapping("/enrollments/{enrollmentId}/completions/{activityId}")
    public EnrollmentResponse complete(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId) {
        return respond(tracking.setCompleted(CurrentMember.require(), enrollmentId, activityId, true));
    }

    @Operation(summary = "Marquer une activité non faite")
    @Authorize(Action.PROGRESS_TRACK)
    @DeleteMapping("/enrollments/{enrollmentId}/completions/{activityId}")
    public EnrollmentResponse uncomplete(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId) {
        return respond(tracking.setCompleted(CurrentMember.require(), enrollmentId, activityId, false));
    }

    private EnrollmentResponse respond(TrackingService.EnrollmentView view) {
        return EnrollmentResponse.of(view, people.of(view.project().holderIds()));
    }
}
