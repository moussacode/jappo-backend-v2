package sn.jappo.program.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.program.api.dto.ProgramDtos.ActivityRequest;
import sn.jappo.program.api.dto.ProgramDtos.ActivityResponse;
import sn.jappo.program.api.dto.ProgramDtos.ContentResponse;
import sn.jappo.program.api.dto.ProgramDtos.MoveRequest;
import sn.jappo.program.api.dto.ProgramDtos.StepRequest;
import sn.jappo.program.api.dto.ProgramDtos.StepResponse;
import sn.jappo.program.app.ContentService;
import sn.jappo.program.domain.Activity;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.util.List;
import java.util.UUID;

/** Étapes et activités d'un programme (docs/api.md, § 8.3) : admin ou coach éditeur. */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class ContentController {

    private final ContentService content;
    private final ResourceService resources;

    public ContentController(ContentService content, ResourceService resources) {
        this.content = content;
        this.resources = resources;
    }

    private ActivityResponse activity(Activity a) {
        return ActivityResponse.of(a, resources.refs(a.resourceIds()));
    }

    private StepResponse step(ContentService.StepContent c) {
        return StepResponse.of(c, resources.refs(sn.jappo.program.api.dto.ProgramDtos.resourceIds(c.activities())));
    }

    private ContentResponse content(ContentService.ProgramContent c) {
        return ContentResponse.of(c, resources.refs(sn.jappo.program.api.dto.ProgramDtos.resourceIds(
                c.steps().stream().flatMap(s -> s.activities().stream()).toList())));
    }

    // ------------------------------------------------------------------ étapes

    @Operation(summary = "Modifier une étape", description = "Titre et description.")
    @Authorize(Action.CONTENT_EDIT)
    @PatchMapping("/steps/{stepId}")
    public StepResponse updateStep(@PathVariable UUID orgId, @PathVariable UUID stepId, @Valid @RequestBody StepRequest body) {
        return StepResponse.of(content.updateStep(CurrentMember.require(), stepId, body.title(), body.description()), List.of(), java.util.Map.of());
    }

    @Operation(summary = "Déplacer une étape", description = "{ position } ; renvoie le contenu réordonné.")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/steps/{stepId}/move")
    public ContentResponse moveStep(@PathVariable UUID orgId, @PathVariable UUID stepId, @Valid @RequestBody MoveRequest body) {
        return content(content.moveStep(CurrentMember.require(), stepId, body.position()));
    }

    @Operation(summary = "Dupliquer une étape", description = "Avec ses activités, juste après.")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/steps/{stepId}/duplicate")
    public ResponseEntity<StepResponse> duplicateStep(@PathVariable UUID orgId, @PathVariable UUID stepId) {
        return ResponseEntity.status(201).body(step(content.duplicateStep(CurrentMember.require(), stepId)));
    }

    @Operation(summary = "Supprimer une étape", description = "Corbeille, avec ses activités ; annulable (restore).")
    @Authorize(Action.CONTENT_EDIT)
    @DeleteMapping("/steps/{stepId}")
    public ResponseEntity<Void> deleteStep(@PathVariable UUID orgId, @PathVariable UUID stepId) {
        content.deleteStep(CurrentMember.require(), stepId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Annuler la suppression d'une étape")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/steps/{stepId}/restore")
    public StepResponse restoreStep(@PathVariable UUID orgId, @PathVariable UUID stepId) {
        return step(content.restoreStep(CurrentMember.require(), stepId));
    }

    @Operation(summary = "Ajouter une activité", description = "Position facultative, sinon en fin d'étape.")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/steps/{stepId}/activities")
    public ResponseEntity<ActivityResponse> addActivity(@PathVariable UUID orgId, @PathVariable UUID stepId,
                                                        @Valid @RequestBody ActivityRequest body) {
        return ResponseEntity.status(201).body(activity(
                content.addActivity(CurrentMember.require(), stepId, body.content(), body.position(), body.resourceIds())));
    }

    // ------------------------------------------------------------------ activités

    @Operation(summary = "Modifier une activité", description = "État complet des champs modifiables (enregistrement au fil de la saisie).")
    @Authorize(Action.CONTENT_EDIT)
    @PatchMapping("/activities/{activityId}")
    public ActivityResponse updateActivity(@PathVariable UUID orgId, @PathVariable UUID activityId,
                                           @Valid @RequestBody ActivityRequest body) {
        return activity(content.updateActivity(CurrentMember.require(), activityId, body.content(), body.resourceIds()));
    }

    @Operation(summary = "Déplacer une activité", description = "{ stepId, position } : réordonner ou changer d'étape ; renvoie le contenu.")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/activities/{activityId}/move")
    public ContentResponse moveActivity(@PathVariable UUID orgId, @PathVariable UUID activityId,
                                        @Valid @RequestBody MoveRequest body) {
        return content(content.moveActivity(CurrentMember.require(), activityId, body.stepId(), body.position()));
    }

    @Operation(summary = "Dupliquer une activité", description = "Copie juste après.")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/activities/{activityId}/duplicate")
    public ResponseEntity<ActivityResponse> duplicateActivity(@PathVariable UUID orgId, @PathVariable UUID activityId) {
        return ResponseEntity.status(201).body(activity(content.duplicateActivity(CurrentMember.require(), activityId)));
    }

    @Operation(summary = "Supprimer une activité", description = "Corbeille ; annulable (restore).")
    @Authorize(Action.CONTENT_EDIT)
    @DeleteMapping("/activities/{activityId}")
    public ResponseEntity<Void> deleteActivity(@PathVariable UUID orgId, @PathVariable UUID activityId) {
        content.deleteActivity(CurrentMember.require(), activityId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Annuler la suppression d'une activité")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/activities/{activityId}/restore")
    public ActivityResponse restoreActivity(@PathVariable UUID orgId, @PathVariable UUID activityId) {
        return activity(content.restoreActivity(CurrentMember.require(), activityId));
    }
}
