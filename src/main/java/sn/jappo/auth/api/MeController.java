package sn.jappo.auth.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.auth.api.dto.AuthDtos.ChangePasswordRequest;
import sn.jappo.auth.api.dto.AuthDtos.EmailRequest;
import sn.jappo.auth.api.dto.AuthDtos.MeResponse;
import sn.jappo.auth.api.dto.AuthDtos.SessionResponse;
import sn.jappo.auth.api.dto.AuthDtos.UpdateMeRequest;
import sn.jappo.auth.app.AuthService;
import sn.jappo.auth.app.MeService;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.security.CurrentUser;

import java.util.UUID;

/** « Mon compte ». Droits : toute personne connectée. docs/api.md, § 8.1. */
@Tag(name = "Mon compte")
@RestController
@RequestMapping("/api/v1/me")
public class MeController {

    private final MeService me;
    private final AuthService auth;
    private final RefreshCookie cookie;

    public MeController(MeService me, AuthService auth, RefreshCookie cookie) {
        this.me = me;
        this.auth = auth;
        this.cookie = cookie;
    }

    @Operation(summary = "Profil et structures de la personne connectée")
    @GetMapping
    public MeResponse get() {
        return MeResponse.of(me.me(CurrentUser.require().id()));
    }

    @Operation(summary = "Modifier son nom")
    @PatchMapping
    public MeResponse update(@Valid @RequestBody UpdateMeRequest body) {
        UUID userId = CurrentUser.require().id();
        me.update(userId, body.firstName(), body.lastName(), body.locale());
        return MeResponse.of(me.me(userId));
    }

    @Operation(summary = "Corriger son adresse email", description = "Seulement tant qu'elle n'est pas vérifiée (faute de "
            + "frappe à la réservation) ; le lien de vérification part à la nouvelle. 409 EMAIL_VERIFIED ou EMAIL_TAKEN.")
    @PutMapping("/email")
    public MeResponse correctEmail(@Valid @RequestBody EmailRequest body) {
        UUID userId = CurrentUser.require().id();
        auth.correctUnverifiedEmail(userId, body.email());
        return MeResponse.of(me.me(userId));
    }

    @Operation(summary = "Changer de mot de passe", description = "Révoque les autres sessions et ouvre une nouvelle session pour cet appareil.")
    @PostMapping("/password")
    public ResponseEntity<SessionResponse> changePassword(@Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request) {
        UserAccount user = me.changePassword(CurrentUser.require().id(), body.currentPassword(), body.newPassword());
        AuthService.Session session = auth.open(user, AuthController.client(request));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.set(session.refresh()))
                .body(new SessionResponse(session.accessToken(), session.expiresInSeconds(), session.userId()));
    }
}
