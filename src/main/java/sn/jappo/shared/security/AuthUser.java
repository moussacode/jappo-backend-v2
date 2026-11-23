package sn.jappo.shared.security;

import sn.jappo.auth.domain.UserAccount;

import java.util.UUID;

/** Personne authentifiée (principal Spring Security). Les rôles dépendent de la structure. */
public record AuthUser(UUID id, String email, UserAccount.PlatformRole platformRole) {

    public boolean isSuperAdmin() {
        return platformRole == UserAccount.PlatformRole.SUPER_ADMIN;
    }
}
