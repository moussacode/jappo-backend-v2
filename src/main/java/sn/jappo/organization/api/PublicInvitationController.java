package sn.jappo.organization.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.auth.api.RefreshCookie;
import sn.jappo.auth.app.AuthService;
import sn.jappo.organization.api.dto.OrganizationDtos.AcceptInvitationRequest;
import sn.jappo.organization.api.dto.OrganizationDtos.AcceptedResponse;
import sn.jappo.organization.api.dto.OrganizationDtos.PublicInvitationResponse;
import sn.jappo.organization.app.InvitationService;
import sn.jappo.shared.security.CurrentUser;

/** Consulter et accepter une invitation par son jeton (hors structure). docs/api.md, § 8.1. */
@Tag(name = "Invitations")
@Validated
@RestController
@RequestMapping("/api/v1/invitations/{token}")
public class PublicInvitationController {

    private final InvitationService invitations;
    private final AuthService auth;
    private final RefreshCookie cookie;

    public PublicInvitationController(InvitationService invitations, AuthService auth, RefreshCookie cookie) {
        this.invitations = invitations;
        this.auth = auth;
        this.cookie = cookie;
    }

    @Operation(summary = "Informations d'une invitation", description = "Public.")
    @GetMapping
    public PublicInvitationResponse info(@PathVariable @Size(max = 100) String token) {
        return PublicInvitationResponse.of(invitations.info(token));
    }

    @Operation(summary = "Accepter une invitation",
            description = "Public ou connecté. Sans session : crée le compte (prénom, nom, mot de passe) et ouvre une session.")
    @PostMapping("/accept")
    public ResponseEntity<AcceptedResponse> accept(@PathVariable @Size(max = 100) String token,
                                                   @Valid @RequestBody AcceptInvitationRequest body,
                                                   HttpServletRequest request) {
        var user = CurrentUser.optional();
        var accepted = invitations.accept(token, user,
                new InvitationService.NewAccount(body.firstName(), body.lastName(), body.password()));
        if (user.isPresent()) {
            return ResponseEntity.ok(new AcceptedResponse(accepted.organizationId(), accepted.memberId(), null, null));
        }
        AuthService.Session session = auth.open(accepted.user(),
                new AuthService.ClientInfo(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT)));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.set(session.refresh()))
                .body(new AcceptedResponse(accepted.organizationId(), accepted.memberId(), session.accessToken(),
                        session.expiresInSeconds()));
    }
}
