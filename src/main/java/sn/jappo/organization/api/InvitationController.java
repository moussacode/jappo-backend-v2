package sn.jappo.organization.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.organization.api.dto.OrganizationDtos.CreateInvitationsRequest;
import sn.jappo.organization.api.dto.OrganizationDtos.InvitationResponse;
import sn.jappo.organization.api.dto.OrganizationDtos.InvitationResult;
import sn.jappo.organization.api.dto.OrganizationDtos.InvitationResults;
import sn.jappo.organization.app.InvitationService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.web.PageResponse;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Invitations de la structure. docs/api.md, § 8.2. */
@Tag(name = "Invitations")
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/invitations")
public class InvitationController {

    private static final Map<String, String> SORTS = Map.of("createdAt", "createdAt", "email", "email");

    private final InvitationService invitations;
    private final Clock clock;

    public InvitationController(InvitationService invitations, Clock clock) {
        this.invitations = invitations;
        this.clock = clock;
    }

    @Operation(summary = "Invitations", description = "Admin : toutes. Coach : les siennes. open=true (défaut) : en attente ou expirées.")
    @Authorize(Action.INVITATION_LIST)
    @GetMapping
    public PageResponse<InvitationResponse> list(@PathVariable UUID orgId,
                                                 @RequestParam(defaultValue = "true") boolean open,
                                                 @RequestParam(required = false) UUID cohortId,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size,
                                                 @RequestParam(required = false) List<String> sort) {
        var pageable = PageResponse.pageable(page, size, sort, SORTS, Sort.by(Sort.Order.desc("createdAt")));
        return PageResponse.of(invitations.list(CurrentMember.require(), open, cohortId, pageable),
                i -> InvitationResponse.of(i, clock.instant()));
    }

    @Operation(summary = "Inviter une ou plusieurs personnes", description = "Admin : tout rôle. Coach : entrepreneurs. Réponse ligne par ligne.")
    @Authorize(Action.INVITATION_CREATE)
    @PostMapping
    public ResponseEntity<InvitationResults> create(@PathVariable UUID orgId, @Valid @RequestBody CreateInvitationsRequest body) {
        var results = invitations.create(CurrentMember.require(), body.items().stream()
                .map(i -> new InvitationService.NewInvitation(i.email(), i.role(), i.proposedProjectName(), i.cohortId()))
                .toList());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new InvitationResults(results.stream().map(r -> InvitationResult.of(r, clock.instant())).toList()));
    }

    @Operation(summary = "Renvoyer", description = "Admin, ou la personne qui a invité. Nouveau lien, valable 7 jours.")
    @Authorize(Action.INVITATION_MANAGE)
    @PostMapping("/{invitationId}/resend")
    public InvitationResponse resend(@PathVariable UUID orgId, @PathVariable UUID invitationId) {
        return InvitationResponse.of(invitations.resend(CurrentMember.require(), invitationId), clock.instant());
    }

    @Operation(summary = "Annuler", description = "Admin, ou la personne qui a invité.")
    @Authorize(Action.INVITATION_MANAGE)
    @DeleteMapping("/{invitationId}")
    public ResponseEntity<Void> revoke(@PathVariable UUID orgId, @PathVariable UUID invitationId) {
        invitations.revoke(CurrentMember.require(), invitationId);
        return ResponseEntity.noContent().build();
    }
}
