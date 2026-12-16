package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.util.UUID;

/** Un message d'un échange avec un coach (étape 45b). */
@Entity
@Table(name = "coach_message")
public class CoachMessage extends TenantEntity {

    @Column(name = "conversation_id", nullable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CoachConversation.Side author;

    @Column(name = "author_user_id", nullable = false)
    private UUID authorUserId;

    @Column(nullable = false)
    private String body;

    /** Clé d'envoi du client (Idempotency-Key) : un message renvoyé n'est pas créé deux fois. */
    @Column(name = "client_key", length = 64, updatable = false)
    private String clientKey;

    protected CoachMessage() {
    }

    public CoachMessage(UUID conversationId, CoachConversation.Side author, UUID authorUserId, String body) {
        this.conversationId = conversationId;
        this.author = author;
        this.authorUserId = authorUserId;
        this.body = body;
    }

    public CoachMessage withClientKey(String key) {
        this.clientKey = key;
        return this;
    }

    public UUID getConversationId() { return conversationId; }
    public CoachConversation.Side getAuthor() { return author; }
    public UUID getAuthorUserId() { return authorUserId; }
    public String getBody() { return body; }
}
