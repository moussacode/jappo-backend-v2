package sn.jappo.organization.api;

import sn.jappo.shared.error.ApiException;
import sn.jappo.organization.api.dto.OrganizationDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.auth.api.dto.AuthDtos.Accepted;
import sn.jappo.auth.app.AuthService.ClientInfo;
import sn.jappo.organization.api.dto.OrganizationDtos.SignupRequest;
import sn.jappo.organization.app.SignupService.SignupCommand;
import sn.jappo.organization.app.SignupService;
import sn.jappo.shared.i18n.Messages;

/** Créer son compte et sa structure. Public. docs/api.md, § 8.1. */
@Tag(name = "Authentification")
@RestController
public class SignupController {

    private final SignupService signups;

    public SignupController(SignupService signups) {
        this.signups = signups;
    }

    @Operation(summary = "Créer son compte et sa structure", description = "Public. Réponse identique que l'email existe ou non ; un lien de vérification est envoyé.")
    @PostMapping("/api/v1/auth/signup")
    public ResponseEntity<Accepted> signup(@Valid @RequestBody SignupRequest body, HttpServletRequest request) {
        SignupService.Space space = body.kind() == OrganizationDtos.SignupKind.COACH ? SignupService.Space.COACH
                : body.kind() == OrganizationDtos.SignupKind.ACCOUNT ? SignupService.Space.NONE : SignupService.Space.ORGANIZATION;
        if (space == SignupService.Space.ORGANIZATION && (body.organizationName() == null || body.organizationName().isBlank())) {
            throw ApiException.invalid("organizationName", "REQUIRED", "error.organization.name");
        }
        signups.signup(new SignupCommand(body.firstName(), body.lastName(), body.email(), body.password(), body.organizationName(), space),
                new ClientInfo(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT)));
        return ResponseEntity.accepted().body(new Accepted(Messages.t("auth.signupSent")));
    }
}
