package sn.jappo.chat.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** Message d'un canal : un texte, et facultativement un fichier joint ou une ressource partagée. */
@Entity
@Table(name = "message")
public class Message extends TenantEntity {

    @Column(name = "channel_id", nullable = false, updatable = false)
    private UUID channelId;

    @Column(name = "author_member_id", nullable = false, updatable = false)
    private UUID authorMemberId;

    @Column(columnDefinition = "TEXT")
    private String body;

    @Column(name = "file_id", updatable = false)
    private UUID fileId;

    @Column(name = "resource_id", updatable = false)
    private UUID resourceId;

    /** Clé d'envoi de l'écran (étape 50, envoi hors ligne) : la même clé ne crée pas de second message. */
    @Column(name = "client_key", length = 64, updatable = false)
    private String clientKey;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Message() {
    }

    public Message(UUID channelId, UUID authorMemberId, String body, UUID fileId, UUID resourceId) {
        this.channelId = channelId;
        this.authorMemberId = authorMemberId;
        this.body = body;
        this.fileId = fileId;
        this.resourceId = resourceId;
    }

    public Message withClientKey(String key) {
        this.clientKey = key;
        return this;
    }

    public void edit(String body, Instant at) {
        this.body = body;
        this.editedAt = at;
    }

    /** Le message reste à sa place, vidé : « Message supprimé ». */
    public void delete(Instant at) {
        this.body = null;
        this.deletedAt = at;
    }

    public boolean isDeleted() { return deletedAt != null; }
    public UUID getChannelId() { return channelId; }
    public UUID getAuthorMemberId() { return authorMemberId; }
    public String getBody() { return body; }
    public UUID getFileId() { return deletedAt == null ? fileId : null; }
    public UUID getResourceId() { return deletedAt == null ? resourceId : null; }
    public Instant getEditedAt() { return editedAt; }
    public Instant getDeletedAt() { return deletedAt; }
}
