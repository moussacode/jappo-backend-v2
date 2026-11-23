package sn.jappo.auth.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.RefreshTokenRepository;
import sn.jappo.auth.domain.RefreshToken;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.SecureTokens;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Jetons de renouvellement : émission, rotation à chaque usage, détection de réutilisation
 * (un jeton déjà remplacé qui revient = vol probable : toute la famille est révoquée).
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    public record Issued(String token, Instant expiresAt) {
    }

    public record Rotation(UUID userId, Issued issued) {
    }

    private final RefreshTokenRepository tokens;
    private final AppProperties properties;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository tokens, AppProperties properties, Clock clock) {
        this.tokens = tokens;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Issued issue(UUID userId, String userAgent, String ip) {
        return create(userId, UUID.randomUUID(), userAgent, ip).issued();
    }

    // La révocation de famille doit être enregistrée même si la requête échoue ensuite (401).
    @Transactional(noRollbackFor = ApiException.class)
    public Rotation rotate(String rawToken, String userAgent, String ip) {
        Instant now = clock.instant();
        RefreshToken current = tokens.findByTokenHash(SecureTokens.hash(rawToken)).orElseThrow(RefreshTokenService::expired);
        if (current.getReplacedById() != null) {
            log.warn("Réutilisation d'un jeton de renouvellement déjà remplacé : famille {} révoquée.", current.getFamilyId());
            tokens.findByFamilyId(current.getFamilyId()).forEach(t -> t.revoke(now));
            throw expired();
        }
        if (!current.isUsable(now)) throw expired();
        Created next = create(current.getUserId(), current.getFamilyId(), userAgent, ip);
        current.replaceBy(next.entity().getId(), now);
        return new Rotation(current.getUserId(), next.issued());
    }

    /** Déconnexion de cet appareil : révoque la famille du jeton présenté. */
    @Transactional
    public void revokeFamily(String rawToken) {
        Instant now = clock.instant();
        tokens.findByTokenHash(SecureTokens.hash(rawToken))
                .ifPresent(t -> tokens.findByFamilyId(t.getFamilyId()).forEach(f -> f.revoke(now)));
    }

    /** Déconnexion de tous les appareils. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeAll(UUID userId) {
        Instant now = clock.instant();
        tokens.findByUserIdAndRevokedAtIsNull(userId).forEach(t -> t.revoke(now));
    }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purgeExpired() {
        int purged = tokens.deleteExpired(clock.instant().minus(java.time.Duration.ofDays(1)));
        if (purged > 0) log.info("{} jetons de renouvellement expirés supprimés.", purged);
    }

    private record Created(RefreshToken entity, Issued issued) {
    }

    private Created create(UUID userId, UUID familyId, String userAgent, String ip) {
        String raw = SecureTokens.generate();
        Instant expiresAt = clock.instant().plus(properties.jwt().refreshTtl());
        RefreshToken token = tokens.save(new RefreshToken(userId, familyId, SecureTokens.hash(raw), expiresAt, userAgent, ip));
        return new Created(token, new Issued(raw, expiresAt));
    }

    private static ApiException expired() {
        return ApiException.unauthenticated("Votre session a expiré. Reconnectez-vous.");
    }
}
