package sn.jappo.program.api;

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
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import sn.jappo.program.api.dto.ProgramDtos.ContentResponse;
import sn.jappo.program.api.dto.ProgramDtos.CreateProgramRequest;
import sn.jappo.program.api.dto.ProgramDtos.EditorsRequest;
import sn.jappo.program.api.dto.ProgramDtos.ProgramResponse;
import sn.jappo.program.api.dto.ProgramDtos.ProgramSummaryResponse;
import sn.jappo.program.api.dto.ProgramDtos.StepRequest;
import sn.jappo.program.api.dto.ProgramDtos.StepResponse;
import sn.jappo.program.api.dto.ProgramDtos.UpdateProgramRequest;
import sn.jappo.program.app.ContentService;
import sn.jappo.program.app.ProgramService;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import sn.jappo.shared.web.Items;

/** Programmes de la structure (docs/api.md, § 8.3). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/programs")
public class ProgramController {

    private final ProgramService programs;
    private final ContentService content;
    private final sn.jappo.resource.app.ResourceService resources;

    public ProgramController(ProgramService programs, ContentService content, sn.jappo.resource.app.ResourceService resources) {
        this.resources = resources;
        this.programs = programs;
        this.content = content;
    }

    @Operation(summary = "Programmes", description = "Dans l'ordre de leur chaîne (barre latérale). archived=true : les archivés.")
    @Authorize(Action.PROGRAM_VIEW)
    @GetMapping
    public Items<ProgramSummaryResponse> list(@PathVariable UUID orgId,
                                                          @RequestParam(defaultValue = "false") boolean archived) {
        return new Items<>(programs.list(archived).stream().map(ProgramSummaryResponse::of).toList());
    }

    @Operation(summary = "Créer un programme")
    @Authorize(Action.PROGRAM_MANAGE)
    @PostMapping
    public ResponseEntity<ProgramResponse> create(@PathVariable UUID orgId, @Valid @RequestBody CreateProgramRequest body) {
        ProgramResponse created = ProgramResponse.of(programs.create(CurrentMember.require(), body.title(), body.description()));
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").build(created.id()))
                .body(created);
    }

    @Operation(summary = "Un programme", description = "Programme suivant, éditeurs, compteurs, et si la personne peut modifier le contenu.")
    @Authorize(Action.PROGRAM_VIEW)
    @GetMapping("/{programId}")
    public ProgramResponse get(@PathVariable UUID orgId, @PathVariable UUID programId) {
        return ProgramResponse.of(programs.get(CurrentMember.require(), programId));
    }

    @Operation(summary = "Modifier un programme", description = "Titre, description, programme suivant (refus si boucle). Exige la version.")
    @Authorize(Action.PROGRAM_MANAGE)
    @PatchMapping("/{programId}")
    public ProgramResponse update(@PathVariable UUID orgId, @PathVariable UUID programId,
                                  @Valid @RequestBody UpdateProgramRequest body) {
        return ProgramResponse.of(programs.update(CurrentMember.require(), programId, body.version(), body.title(),
                body.description(), body.nextProgramId()));
    }

    @Operation(summary = "Coachs éditeurs")
    @Authorize(Action.PROGRAM_MANAGE)
    @PutMapping("/{programId}/editors")
    public ProgramResponse editors(@PathVariable UUID orgId, @PathVariable UUID programId, @Valid @RequestBody EditorsRequest body) {
        return ProgramResponse.of(programs.replaceEditors(CurrentMember.require(), programId, body.memberIds()));
    }

    @Operation(summary = "Dupliquer", description = "Copie du contenu, sans cohortes ni éditeurs.")
    @Authorize(Action.PROGRAM_MANAGE)
    @PostMapping("/{programId}/duplicate")
    public ResponseEntity<ProgramResponse> duplicate(@PathVariable UUID orgId, @PathVariable UUID programId) {
        ProgramResponse copy = ProgramResponse.of(programs.duplicate(CurrentMember.require(), programId));
        return ResponseEntity.status(201).body(copy);
    }

    @Operation(summary = "Archiver")
    @Authorize(Action.PROGRAM_MANAGE)
    @PostMapping("/{programId}/archive")
    public ProgramResponse archive(@PathVariable UUID orgId, @PathVariable UUID programId) {
        return ProgramResponse.of(programs.archive(CurrentMember.require(), programId, true));
    }

    @Operation(summary = "Désarchiver")
    @Authorize(Action.PROGRAM_MANAGE)
    @PostMapping("/{programId}/unarchive")
    public ProgramResponse unarchive(@PathVariable UUID orgId, @PathVariable UUID programId) {
        return ProgramResponse.of(programs.archive(CurrentMember.require(), programId, false));
    }

    @Operation(summary = "Supprimer", description = "Corbeille si aucune cohorte ; sinon 409 HAS_HISTORY (archiver).")
    @Authorize(Action.PROGRAM_MANAGE)
    @DeleteMapping("/{programId}")
    public ResponseEntity<Void> delete(@PathVariable UUID orgId, @PathVariable UUID programId) {
        programs.delete(programId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Annuler la suppression")
    @Authorize(Action.PROGRAM_MANAGE)
    @PostMapping("/{programId}/restore")
    public ProgramResponse restore(@PathVariable UUID orgId, @PathVariable UUID programId) {
        return ProgramResponse.of(programs.restore(CurrentMember.require(), programId));
    }

    // ------------------------------------------------------------------ contenu

    @Operation(summary = "Contenu", description = "Étapes et activités, dans l'ordre ; canEdit indique si la personne peut le modifier.")
    @Authorize(Action.PROGRAM_VIEW)
    @GetMapping("/{programId}/content")
    public ContentResponse content(@PathVariable UUID orgId, @PathVariable UUID programId) {
        var c = content.content(CurrentMember.require(), programId);
        return ContentResponse.of(c, resources.refs(sn.jappo.program.api.dto.ProgramDtos.resourceIds(
                c.steps().stream().flatMap(s -> s.activities().stream()).toList())));
    }

    @Operation(summary = "Ajouter une étape", description = "Position facultative, sinon en fin.")
    @Authorize(Action.CONTENT_EDIT)
    @PostMapping("/{programId}/steps")
    public ResponseEntity<StepResponse> addStep(@PathVariable UUID orgId, @PathVariable UUID programId,
                                                @Valid @RequestBody StepRequest body) {
        Step step = content.addStep(CurrentMember.require(), programId, body.title(), body.description(), body.position());
        return ResponseEntity.status(201).body(StepResponse.of(step, List.of(), java.util.Map.of()));
    }
}
