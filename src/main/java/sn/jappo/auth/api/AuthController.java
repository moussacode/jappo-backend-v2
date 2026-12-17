package sn.jappo.auth.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.auth.api.dto.AuthDtos.Accepted;
import sn.jappo.auth.api.dto.AuthDtos.EmailRequest;
import sn.jappo.auth.api.dto.AuthDtos.GoogleRequest;
import sn.jappo.auth.api.dto.AuthDtos.LoginRequest;
import sn.jappo.auth.api.dto.AuthDtos.QuickSignupRequest;
import sn.jappo.auth.api.dto.AuthDtos.ResetPasswordRequest;
import sn.jappo.auth.api.dto.AuthDtos.SessionResponse;
import sn.jappo.auth.api.dto.AuthDtos.TokenRequest;
import sn.jappo.auth.app.AuthService;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentUser;

import sn.jappo.shared.i18n.Messages;

/** Authentification. Droits : public, sauf logout-everywhere (connecté). docs/api.md, § 8.1. */
@Tag(name = "Authentification")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService auth;
    private final RefreshCookie cookie;

    public AuthController(AuthService auth, RefreshCookie cookie) {
        this.auth = auth;
        this.cookie = cookie;
    }

    @Operation(summary = "Se connecter", description = "Public. 5 essais par minute (IP et email). Pose le cookie de renouvellement.")
    @PostMapping("/login")
    public ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        return session(auth.login(body.email(), body.password(), client(request)));
    }

    @Operation(summary = "Se connecter avec Google", description = "Public. Compte existant, sauf avec create=true "
            + "(réservation) : le compte est alors créé, adresse vérifiée par Google.")
    @PostMapping("/google")
    public ResponseEntity<SessionResponse> google(@Valid @RequestBody GoogleRequest body, HttpServletRequest request) {
        return session(auth.loginWithGoogle(body.idToken(), client(request), Boolean.TRUE.equals(body.create())));
    }

    @Operation(summary = "Créer son compte dans une réservation", description = "Public, 20 par heure et par IP. "
            + "Ouvre la session sans attendre la vérification de l'adresse (lien envoyé par email). 409 ACCOUNT_EXISTS : se connecter.")
    @PostMapping("/quick-signup")
    public ResponseEntity<SessionResponse> quickSignup(@Valid @RequestBody QuickSignupRequest body, HttpServletRequest request) {
        return session(auth.registerAndOpen(new AuthService.NewAccount(body.firstName(), body.lastName(), body.email(),
                body.password()), client(request)));
    }

    @Operation(summary = "Renouveler le jeton d'accès", description = "Public (cookie). En-tête X-Requested-With: jappo obligatoire.")
    @PostMapping("/refresh")
    public ResponseEntity<SessionResponse> refresh(HttpServletRequest request) {
        cookie.checkOrigin(request);
        String raw = cookie.read(request).orElseThrow(() -> ApiException.unauthenticated("error.auth.sessionExpired"));
        return session(auth.refresh(raw, client(request)));
    }

    @Operation(summary = "Se déconnecter de cet appareil", description = "Public (cookie).")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        cookie.checkOrigin(request);
        auth.logout(cookie.read(request).orElse(null));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.clear()).build();
    }

    @Operation(summary = "Se déconnecter de tous les appareils", description = "Connecté.")
    @PostMapping("/logout-everywhere")
    public ResponseEntity<Void> logoutEverywhere() {
        auth.logoutEverywhere(CurrentUser.require().id());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.clear()).build();
    }

    @Operation(summary = "Mot de passe oublié", description = "Public. Réponse identique que l'email existe ou non. 3 par heure.")
    @PostMapping("/password/forgot")
    public ResponseEntity<Accepted> forgot(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        auth.forgotPassword(body.email(), client(request));
        return ResponseEntity.accepted().body(new Accepted(Messages.t("auth.resetSent")));
    }

    @Operation(summary = "Choisir un nouveau mot de passe", description = "Public, avec le jeton reçu. Révoque toutes les sessions.")
    @PostMapping("/password/reset")
    public ResponseEntity<Void> reset(@Valid @RequestBody ResetPasswordRequest body) {
        auth.resetPassword(body.token(), body.password());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Confirmer son adresse email", description = "Public, avec le jeton reçu. Ouvre une session "
            + "(comme une connexion) : le lien prouve que la boîte est à la personne.")
    @PostMapping("/email/verify")
    public ResponseEntity<SessionResponse> verify(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
        return session(auth.verifyEmail(body.token(), client(request)));
    }

    @Operation(summary = "Renvoyer le lien de confirmation", description = "Public. Réponse identique que l'email existe ou non.")
    @PostMapping("/email/resend")
    public ResponseEntity<Accepted> resend(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        auth.resendVerification(body.email(), client(request));
        return ResponseEntity.accepted().body(new Accepted(Messages.t("auth.verifyResent")));
    }

    private ResponseEntity<SessionResponse> session(AuthService.Session session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.set(session.refresh()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new SessionResponse(session.accessToken(), session.expiresInSeconds(), session.userId()));
    }

    static AuthService.ClientInfo client(HttpServletRequest request) {
        return new AuthService.ClientInfo(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
    }

}
