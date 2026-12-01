package sn.jappo.assistant.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Une action proposée par l'assistant (planifier une séance, écrire un message…) : rien n'est fait
 * tant que la personne n'a pas confirmé. Elle s'exécute alors avec ses droits normaux.
 * {@code payload} : les paramètres, l'aperçu montré et, une fois faite, le résultat (JSON).
 */
@Entity
@Table(name = "ai_pending_action")
public class AiPendingAction extends TenantEntity {

    public enum Status { PENDING, CONFIRMED, REJECTED, FAILED }

    /** Une proposition non confirmée expire au bout d'un jour. */
    public static final Duration VALIDITY = Duration.ofDays(1);

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(name = "action_type", nullable = false, length = 50, updatable = false)
    private String type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "json")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by_member_id")
    private UUID resolvedByMemberId;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    protected AiPendingAction() {
    }

    public AiPendingAction(UUID messageId, String type, String payload, Instant now) {
        this.messageId = messageId;
        this.type = type;
        this.payload = payload;
        this.expiresAt = now.plus(VALIDITY);
    }

    public boolean isOpen(Instant now) {
        return status == Status.PENDING && now.isBefore(expiresAt);
    }

    public void confirmed(UUID by, Instant at, String payload) {
        this.status = Status.CONFIRMED;
        this.resolvedByMemberId = by;
        this.resolvedAt = at;
        this.payload = payload;
    }

    public void rejected(UUID by, Instant at) {
        this.status = Status.REJECTED;
        this.resolvedByMemberId = by;
        this.resolvedAt = at;
    }

    public void failed(UUID by, Instant at, String error) {
        this.status = Status.FAILED;
        this.resolvedByMemberId = by;
        this.resolvedAt = at;
        this.errorMessage = error;
    }

    public UUID getMessageId() { return messageId; }
    public String getType() { return type; }
    public String getPayload() { return payload; }
    public Status getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public String getErrorMessage() { return errorMessage; }
}
