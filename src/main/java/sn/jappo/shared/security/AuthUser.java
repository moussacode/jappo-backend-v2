package sn.jappo.shared.security;

import java.util.UUID;

/** Personne authentifiée (principal Spring Security). Les rôles dépendent de la structure. */
public record AuthUser(UUID id, String email, PlatformRole platformRole) {

    public boolean isSuperAdmin() {
        return platformRole == PlatformRole.SUPER_ADMIN;
    }
}
