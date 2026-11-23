package sn.jappo.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.UUID;

/** Jeton à usage unique (vérification d'email, réinitialisation du mot de passe), stocké haché. */
@Entity
@Table(name = "one_time_token")
public class OneTimeToken extends BaseEntity {

    public enum Purpose { EMAIL_VERIFICATION, PASSWORD_RESET }

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Purpose purpose;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    protected OneTimeToken() {
    }

    public OneTimeToken(UUID userId, Purpose purpose, String tokenHash, Instant expiresAt) {
        this.userId = userId;
        this.purpose = purpose;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public boolean isUsable(Instant now) {
        return consumedAt == null && now.isBefore(expiresAt);
    }

    public void consume(Instant now) {
        consumedAt = now;
    }

    public UUID getUserId() { return userId; }
    public Purpose getPurpose() { return purpose; }
}
