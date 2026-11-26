package sn.jappo.deliverable.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Message du fil d'un livrable. Les décisions du coach (correction demandée, validé, rouvert) y
 * laissent aussi leur trace, avec leur texte. On peut modifier ou supprimer son propre message
 * pendant 15 minutes ; un message supprimé reste dans le fil (« message supprimé »).
 */
@Entity
@Table(name = "deliverable_comment")
public class DeliverableComment extends TenantEntity {

    public enum Kind { COMMENT, CHANGES_REQUESTED, APPROVED, REOPENED }

    public static final Duration EDIT_WINDOW = Duration.ofMinutes(15);

    @Column(name = "deliverable_id", nullable = false, updatable = false)
    private UUID deliverableId;

    @Column(name = "author_member_id", nullable = false, updatable = false)
    private UUID authorMemberId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Kind kind;

    @Column(columnDefinition = "text")
    private String body;

    @Column(name = "version_id", updatable = false)
    private UUID versionId;

    @Column(name = "correction_due_date", updatable = false)
    private LocalDate correctionDueDate;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected DeliverableComment() {
    }

    public DeliverableComment(UUID deliverableId, UUID authorMemberId, Kind kind, String body, UUID versionId, LocalDate correctionDueDate) {
        this.deliverableId = deliverableId;
        this.authorMemberId = authorMemberId;
        this.kind = kind;
        this.body = body;
        this.versionId = versionId;
        this.correctionDueDate = correctionDueDate;
    }

    /** Modifiable par son auteur, 15 minutes, s'il s'agit d'un simple message. */
    public boolean editableBy(UUID memberId, Instant now) {
        return kind == Kind.COMMENT && deletedAt == null && authorMemberId.equals(memberId)
                && getCreatedAt() != null && now.isBefore(getCreatedAt().plus(EDIT_WINDOW));
    }

    public void edit(String body, Instant at) {
        this.body = body;
        this.editedAt = at;
    }

    public void delete(Instant at) {
        this.body = null;
        this.deletedAt = at;
    }

    public UUID getDeliverableId() { return deliverableId; }
    public UUID getAuthorMemberId() { return authorMemberId; }
    public Kind getKind() { return kind; }
    public String getBody() { return body; }
    public UUID getVersionId() { return versionId; }
    public LocalDate getCorrectionDueDate() { return correctionDueDate; }
    public Instant getEditedAt() { return editedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public boolean isDeleted() { return deletedAt != null; }
}
