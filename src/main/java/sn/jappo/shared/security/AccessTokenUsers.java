package sn.jappo.shared.security;

import java.util.Optional;
import java.util.UUID;

/**
 * Les comptes, vus par la sécurité : fourni par le module auth (inversion de dépendance, la base
 * commune ne connaît pas les modules au-dessus d'elle).
 */
public interface AccessTokenUsers {

    /** La personne d'un jeton d'accès, si son compte est actif et la version du jeton encore valable. */
    Optional<AuthUser> activeUser(UUID userId, int tokenVersion);
}
