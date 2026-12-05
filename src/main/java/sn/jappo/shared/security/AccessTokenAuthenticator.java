package sn.jappo.shared.security;

import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Transforme un jeton d'accès en personne authentifiée : signature et expiration valides,
 * compte actif, version des jetons à jour (sinon le jeton a été révoqué). Utilisé par
 * l'API (en-tête Authorization) et par le WebSocket (connexion STOMP).
 */
@Component
public class AccessTokenAuthenticator {

    private final JwtService jwt;
    private final AccessTokenUsers users;

    public AccessTokenAuthenticator(JwtService jwt, AccessTokenUsers users) {
        this.jwt = jwt;
        this.users = users;
    }

    public Optional<AuthUser> authenticate(String token) {
        return jwt.verify(token).flatMap(claims -> users.activeUser(claims.userId(), claims.tokenVersion()));
    }
}
