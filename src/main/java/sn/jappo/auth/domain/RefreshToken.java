package sn.jappo.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Jeton de renouvellement (cookie httpOnly), stocké haché. Rotation à chaque usage :
 * le jeton utilisé pointe vers son remplaçant ; réutiliser un jeton déjà remplacé
 * révoque toute la famille.
 */
@Entity
@Table(name = "refresh_token")
public class RefreshToken extends BaseEntity {

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "family_id", nullable = false)
    private UUID familyId;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "replaced_by_id")
    private UUID replacedById;

    @Column(name = "user_agent")
    private String userAgent;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    protected RefreshToken() {
    }

    public RefreshToken(UUID userId, UUID familyId, String tokenHash, Instant expiresAt, String userAgent, String ipAddress) {
        this.userId = userId;
        this.familyId = familyId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.userAgent = userAgent == null ? null : userAgent.substring(0, Math.min(255, userAgent.length()));
        this.ipAddress = ipAddress;
    }

    public boolean isUsable(Instant now) {
        return revokedAt == null && replacedById == null && now.isBefore(expiresAt);
    }

    public void replaceBy(UUID next, Instant now) {
        this.replacedById = next;
        this.revokedAt = now;
    }

    public void revoke(Instant now) {
        if (revokedAt == null) revokedAt = now;
    }

    public UUID getUserId() { return userId; }
    public UUID getFamilyId() { return familyId; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getReplacedById() { return replacedById; }
}
