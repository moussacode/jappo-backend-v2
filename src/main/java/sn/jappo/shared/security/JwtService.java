package sn.jappo.shared.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;
import sn.jappo.shared.config.AppProperties;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * Jetons d'accès : JWT signé (HS256), durée courte (15 min par défaut). Contenu minimal :
 * identifiant du compte et version des jetons (révocation). Aucun rôle : les droits
 * dépendent de la structure et sont vérifiés à chaque requête.
 */
@Service
public class JwtService {

    public record AccessClaims(UUID userId, int tokenVersion) {
    }

    private static final String ISSUER = "jappo";
    private static final String TOKEN_VERSION = "tv";

    private final SecretKey key;
    private final Duration ttl;
    private final Clock clock;

    public JwtService(AppProperties properties, Clock clock) {
        byte[] secret = Decoders.BASE64.decode(properties.jwt().secret());
        if (secret.length < 32) {
            throw new IllegalStateException("JWT_SECRET doit faire au moins 256 bits (32 octets, encodés en Base64).");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.ttl = properties.jwt().accessTtl();
        this.clock = clock;
    }

    public String issue(UUID userId, int tokenVersion) {
        Instant now = clock.instant();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim(TOKEN_VERSION, tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key)
                .compact();
    }

    public Duration ttl() {
        return ttl;
    }

    /** Jeton valide (signature, émetteur, expiration) ; sinon vide. */
    public Optional<AccessClaims> verify(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            Integer version = claims.get(TOKEN_VERSION, Integer.class);
            return Optional.of(new AccessClaims(UUID.fromString(claims.getSubject()), version == null ? -1 : version));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
