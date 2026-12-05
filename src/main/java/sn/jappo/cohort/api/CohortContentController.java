package sn.jappo.cohort.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.api.dto.CohortDtos.CohortActivityRequest;
import sn.jappo.cohort.api.dto.CohortDtos.CohortActivityResponse;
import sn.jappo.cohort.api.dto.CohortDtos.CohortContentResponse;
import sn.jappo.cohort.api.dto.CohortDtos.CohortMoveRequest;
import sn.jappo.cohort.app.CohortContentService;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.TrackingService;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Activités ajoutées dans une cohorte, pour tous ses projets ou un seul (docs/api.md, § 8.4).
 * Admin et coachs de la cohorte ; le programme n'est pas touché.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class CohortContentController {

    private final CohortContentService content;
    private final CohortService cohorts;
    private final TrackingService tracking;
    private final ResourceService resources;

    public CohortContentController(CohortContentService content, CohortService cohorts, TrackingService tracking,
                                   ResourceService resources) {
        this.content = content;
        this.cohorts = cohorts;
        this.tracking = tracking;
        this.resources = resources;
    }

    @Operation(summary = "Ajouter une activité à la cohorte", description = "Sans `enrollmentId` : pour tous les projets ; avec : "
            + "ponctuelle, pour ce seul projet. Les porteurs concernés sont prévenus (`activity.added`).")
    @Authorize(Action.COHORT_PLAN)
    @PostMapping("/cohort-steps/{stepId}/activities")
    @ResponseStatus(HttpStatus.CREATED)
    public CohortActivityResponse add(@PathVariable UUID orgId, @PathVariable UUID stepId, @Valid @RequestBody CohortActivityRequest body) {
        var current = CurrentMember.require();
        return response(current, content.add(current, stepId, body.content(), body.dueDateOverride(), body.enrollmentId(),
                body.position(), body.resourceIds()));
    }

    @Operation(summary = "Modifier une activité ajoutée", description = "État complet. Une activité copiée du programme : 409 "
            + "`FROM_PROGRAM` (seules son échéance et ses ressources s'ajustent).")
    @Authorize(Action.COHORT_PLAN)
    @PutMapping("/cohort-activities/{activityId}")
    public CohortActivityResponse update(@PathVariable UUID orgId, @PathVariable UUID activityId,
                                         @Valid @RequestBody CohortActivityRequest body) {
        var current = CurrentMember.require();
        return response(current, content.update(current, activityId, body.content(), body.dueDateOverride(), body.resourceIds()));
    }

    @Operation(summary = "Déplacer une activité ajoutée", description = "{ stepId, position } ; renvoie le contenu. Copiée du "
            + "programme : 409 `FROM_PROGRAM`.")
    @Authorize(Action.COHORT_PLAN)
    @PostMapping("/cohort-activities/{activityId}/move")
    public CohortContentResponse move(@PathVariable UUID orgId, @PathVariable UUID activityId, @Valid @RequestBody CohortMoveRequest body) {
        var current = CurrentMember.require();
        var cohort = content.move(current, activityId, body.stepId(), body.position());
        var c = tracking.content(current, cohort.getId());
        Set<UUID> attached = new HashSet<>();
        c.activities().forEach(a -> attached.addAll(a.resourceIds()));
        return CohortContentResponse.of(c, resources.refs(attached));
    }

    @Operation(summary = "Supprimer une activité ajoutée", description = "Seulement si aucun projet ne l'a commencée : sinon 409 "
            + "`HAS_HISTORY` (la rendre facultative). Copiée du programme : 409 `FROM_PROGRAM`.")
    @Authorize(Action.COHORT_PLAN)
    @DeleteMapping("/cohort-activities/{activityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID activityId) {
        content.delete(CurrentMember.require(), activityId);
    }

    @Operation(summary = "Annuler la suppression d'une activité ajoutée", description = "Elle revient à sa place.")
    @Authorize(Action.COHORT_PLAN)
    @PostMapping("/cohort-activities/{activityId}/restore")
    public CohortActivityResponse restore(@PathVariable UUID orgId, @PathVariable UUID activityId) {
        var current = CurrentMember.require();
        return response(current, content.restore(current, activityId));
    }

    private CohortActivityResponse response(CurrentMember current, CohortActivity activity) {
        return CohortActivityResponse.of(activity, cohorts.get(current, activity.getCohortId()).getStartDate(),
                resources.refs(activity.resourceIds()));
    }
}
