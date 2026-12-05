package sn.jappo.deliverable.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.program.domain.Activity;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Version d'un livrable. Sans numéro, c'est le brouillon (texte ou document, un seul par livrable,
 * visible des porteurs seulement). Une version rendue est figée : numéro, date, auteur, contenu.
 */
@Entity
@Table(name = "deliverable_version")
public class DeliverableVersion extends TenantEntity {

    @Column(name = "deliverable_id", nullable = false, updatable = false)
    private UUID deliverableId;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer number;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "submitted_by_member_id")
    private UUID submittedByMemberId;

    /** Clé envoyée par l'écran pour ce rendu : un nouvel essai avec la même clé ne crée rien. */
    @Column(name = "submission_key", length = 64, updatable = false)
    private String submissionKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "content_type", nullable = false)
    private Activity.DeliverableFormat contentType;

    @Column(name = "text_body", columnDefinition = "mediumtext")
    private String textBody;

    @Column(name = "link_url", length = 2048)
    private String linkUrl;

    @Column(name = "file_id")
    private UUID fileId;

    @Column(name = "document_template_id")
    private UUID documentTemplateId;

    @Column(name = "document_definition_version")
    private Integer documentDefinitionVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "document_data", columnDefinition = "json")
    private String documentData;

    public String getSubmissionKey() {
        return submissionKey;
    }

    protected DeliverableVersion() {
    }

    private DeliverableVersion(UUID deliverableId, Activity.DeliverableFormat contentType) {
        this.deliverableId = deliverableId;
        this.contentType = contentType;
    }

    public static DeliverableVersion text(UUID deliverableId, String body) {
        DeliverableVersion v = new DeliverableVersion(deliverableId, Activity.DeliverableFormat.TEXT);
        v.textBody = body;
        return v;
    }

    public static DeliverableVersion link(UUID deliverableId, String url) {
        DeliverableVersion v = new DeliverableVersion(deliverableId, Activity.DeliverableFormat.LINK);
        v.linkUrl = url;
        return v;
    }

    public static DeliverableVersion file(UUID deliverableId, UUID fileId) {
        DeliverableVersion v = new DeliverableVersion(deliverableId, Activity.DeliverableFormat.FILE);
        v.fileId = fileId;
        return v;
    }

    public static DeliverableVersion document(UUID deliverableId, UUID templateId, int definitionVersion, String data) {
        DeliverableVersion v = new DeliverableVersion(deliverableId, Activity.DeliverableFormat.DOCUMENT);
        v.documentTemplateId = templateId;
        v.documentDefinitionVersion = definitionVersion;
        v.documentData = data;
        return v;
    }

    /** Fige la version : elle reçoit son numéro, sa date et son auteur. */
    public void submit(int number, Instant at, UUID byMemberId, String submissionKey) {
        this.submissionKey = submissionKey;
        this.number = number;
        this.submittedAt = at;
        this.submittedByMemberId = byMemberId;
    }

    /** Remplace le contenu d'un brouillon (jamais celui d'une version rendue). */
    public void updateDraft(String textBody, Integer definitionVersion, String documentData) {
        if (!isDraft()) throw new IllegalStateException("Une version rendue ne se modifie pas.");
        if (contentType == Activity.DeliverableFormat.TEXT) {
            this.textBody = textBody;
        } else {
            this.documentDefinitionVersion = definitionVersion;
            this.documentData = documentData;
        }
    }

    public boolean isDraft() { return number == null; }
    public UUID getDeliverableId() { return deliverableId; }
    public Integer getNumber() { return number; }
    public Instant getSubmittedAt() { return submittedAt; }
    public UUID getSubmittedByMemberId() { return submittedByMemberId; }
    public Activity.DeliverableFormat getContentType() { return contentType; }
    public String getTextBody() { return textBody; }
    public String getLinkUrl() { return linkUrl; }
    public UUID getFileId() { return fileId; }
    public UUID getDocumentTemplateId() { return documentTemplateId; }
    public Integer getDocumentDefinitionVersion() { return documentDefinitionVersion; }
    public String getDocumentData() { return documentData; }
}
