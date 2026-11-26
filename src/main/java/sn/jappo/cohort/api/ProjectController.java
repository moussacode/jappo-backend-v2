package sn.jappo.cohort.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.api.dto.CohortDtos.PersonResponse;
import sn.jappo.cohort.api.dto.CohortDtos.ProjectInfo;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.ProjectService;
import sn.jappo.cohort.domain.Project;
import sn.jappo.file.app.FileService;
import sn.jappo.organization.domain.Invitation;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Fiche d'un projet, logo et porteurs (docs/api.md, § 8.5). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/projects/{projectId}")
public class ProjectController {

    public record UpdateRequest(@NotNull Integer version, @Size(max = 150) String name, @Size(max = 200) String tagline,
                                @Size(max = 5000) String description, @Size(max = 100) String sector, @Size(max = 100) String city,
                                @Size(max = 2048) String website) {
    }

    public record LogoRequest(@NotNull UUID fileId) {
    }

    public record InviteRequest(@NotNull @Size(max = 254) String email) {
    }

    public record InvitationItem(UUID id, String email, Instant createdAt, Instant expiresAt) {
        static InvitationItem of(Invitation i) {
            return new InvitationItem(i.getId(), i.getEmail(), i.getCreatedAt(), i.getExpiresAt());
        }
    }

    public record TeamResponse(List<PersonResponse> holders, List<InvitationItem> invitations, boolean canEdit) {
    }

    private final ProjectService service;
    private final People people;

    public ProjectController(ProjectService service, People people) {
        this.service = service;
        this.people = people;
    }

    @Operation(summary = "Modifier la fiche du projet", description = "Porteurs et admin. `version` évite d'écraser les changements d'un autre porteur.")
    @Authorize(Action.PROJECT_EDIT)
    @PatchMapping
    public ProjectInfo update(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody UpdateRequest r) {
        return ProjectInfo.of(service.update(CurrentMember.require(), projectId, r.version(),
                new Project.Profile(r.name(), r.tagline(), r.description(), r.sector(), r.city(), r.website())));
    }

    @Operation(summary = "Changer le logo", description = "Image PNG, JPEG ou WebP déjà téléversée, 2 Mo au plus.")
    @Authorize(Action.PROJECT_EDIT)
    @PutMapping("/logo")
    public ProjectInfo setLogo(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody LogoRequest r) {
        return ProjectInfo.of(service.setLogo(CurrentMember.require(), projectId, r.fileId()));
    }

    @Operation(summary = "Retirer le logo")
    @Authorize(Action.PROJECT_EDIT)
    @DeleteMapping("/logo")
    public ProjectInfo removeLogo(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        return ProjectInfo.of(service.removeLogo(CurrentMember.require(), projectId));
    }

    @Operation(summary = "Logo du projet", description = "Image affichée telle quelle (types d'image sûrs uniquement).")
    @Authorize(Action.PROGRESS_TRACK)
    @GetMapping("/logo")
    public ResponseEntity<InputStreamResource> logo(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        FileService.Download d = service.logo(CurrentMember.require(), projectId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.file().getContentType()))
                .contentLength(d.file().getSizeBytes())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(CacheControl.noCache().cachePrivate())
                .body(new InputStreamResource(d.content()));
    }

    @Operation(summary = "Porteurs du projet", description = "Porteurs, et pour les porteurs et l'admin les invitations en attente.")
    @Authorize(Action.PROGRESS_TRACK)
    @GetMapping("/team")
    public TeamResponse team(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        ProjectService.Team team = service.team(CurrentMember.require(), projectId);
        Map<UUID, People.Person> names = people.of(team.project().holderIds());
        List<PersonResponse> holders = team.project().holderIds().stream().map(names::get).filter(Objects::nonNull)
                .map(p -> new PersonResponse(p.memberId(), p.firstName(), p.lastName()))
                .sorted(Comparator.comparing(PersonResponse::firstName)).toList();
        return new TeamResponse(holders, team.invitations().stream().map(InvitationItem::of).toList(), team.canEdit());
    }

    @Operation(summary = "Inviter un co-porteur", description = "Par email ; un entrepreneur déjà membre accepte une fois connecté.")
    @Authorize(Action.PROJECT_EDIT)
    @PostMapping("/holder-invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public InvitationItem invite(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody InviteRequest r) {
        return InvitationItem.of(service.inviteHolder(CurrentMember.require(), projectId, r.email()));
    }

    @Operation(summary = "Annuler l'invitation d'un co-porteur")
    @Authorize(Action.PROJECT_EDIT)
    @DeleteMapping("/holder-invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID invitationId) {
        service.revokeInvitation(CurrentMember.require(), projectId, invitationId);
    }

    @Operation(summary = "Retirer un porteur", description = "Un projet garde toujours au moins un porteur (409 LAST_HOLDER).")
    @Authorize(Action.PROJECT_EDIT)
    @DeleteMapping("/holders/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeHolder(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID memberId) {
        service.removeHolder(CurrentMember.require(), projectId, memberId);
    }
}
