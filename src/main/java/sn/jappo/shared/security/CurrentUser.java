package sn.jappo.shared.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import sn.jappo.shared.error.ApiException;

import java.util.Optional;
import java.util.UUID;

/** Accès à la personne authentifiée de la requête courante. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Optional<AuthUser> optional() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser user ? Optional.of(user) : Optional.empty();
    }

    public static Optional<UUID> optionalId() {
        return optional().map(AuthUser::id);
    }

    public static AuthUser require() {
        return optional().orElseThrow(() -> ApiException.unauthenticated("error.signInRequired"));
    }
}
