package sn.jappo.assistant.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.util.UUID;

@Entity
@Table(name = "ai_message")
public class AiMessage extends TenantEntity {

    public enum Role { USER, ASSISTANT }

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Role role;

    @Column(nullable = false, columnDefinition = "mediumtext")
    private String content;

    /** Le modèle qui a répondu (réponses de l'assistant). */
    @Column(length = 150, updatable = false)
    private String model;

    protected AiMessage() {
    }

    public AiMessage(UUID conversationId, Role role, String content, String model) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.model = model;
    }

    /** La réponse s'écrit au fil de l'eau : enregistrée vide au début, complétée à la fin. */
    public void complete(String content) {
        this.content = content;
    }

    public UUID getConversationId() { return conversationId; }
    public Role getRole() { return role; }
    public String getContent() { return content; }
}
