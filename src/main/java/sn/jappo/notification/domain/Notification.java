package sn.jappo.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Notification d'un membre, dans une structure. Le contenu (titre, extrait, lien) est figé dans
 * `payload` au moment de l'événement. Si l'email est voulu, `emailDueAt` dit quand l'envoyer :
 * la tâche d'envoi (file d'envoi, « outbox ») la marque envoyée.
 */
@Entity
@Table(name = "notification")
public class Notification extends TenantEntity {

    public static final int MAX_EMAIL_ATTEMPTS = 5;

    @Column(name = "recipient_member_id", nullable = false, updatable = false)
    private UUID recipientMemberId;

    @Column(name = "notification_type", nullable = false, updatable = false, length = 60)
    private String type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false, columnDefinition = "json")
    private String payload;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "email_due_at")
    private Instant emailDueAt;

    @Column(name = "emailed_at")
    private Instant emailedAt;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "email_attempts", nullable = false)
    private int emailAttempts;

    protected Notification() {
    }

    public Notification(UUID recipientMemberId, NotificationType type, String payload, Instant readAt, Instant emailDueAt) {
        this.recipientMemberId = recipientMemberId;
        this.type = type.code();
        this.payload = payload;
        this.readAt = readAt;
        this.emailDueAt = emailDueAt;
    }

    public void markRead(Instant at) {
        if (readAt == null) readAt = at;
    }

    public void emailed(Instant at) {
        emailedAt = at;
    }

    /** Échec d'envoi : on réessaiera à la prochaine tâche, sauf après 5 essais. */
    public void emailFailed() {
        emailAttempts++;
        if (emailAttempts >= MAX_EMAIL_ATTEMPTS) emailDueAt = null;
    }

    public boolean isRead() { return readAt != null; }
    public UUID getRecipientMemberId() { return recipientMemberId; }
    public String getType() { return type; }
    public String getPayload() { return payload; }
    public Instant getReadAt() { return readAt; }
    public Instant getEmailDueAt() { return emailDueAt; }
    public Instant getEmailedAt() { return emailedAt; }
}
