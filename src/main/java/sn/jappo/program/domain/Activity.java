package sn.jappo.program.domain;

import jakarta.persistence.Column;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Activité d'une étape (docs/produit.md, § 6.2) : tâche, atelier, ressource ou séance, avec au plus
 * un livrable attendu (format, et pour un document, son modèle).
 */
@Entity
@Table(name = "activity")
public class Activity extends TenantEntity implements Positioned {

    public enum Kind { TASK, WORKSHOP, RESOURCE, SESSION }

    public enum DeliverableFormat { FILE, LINK, TEXT, DOCUMENT }

    /** Contenu modifiable d'une activité, tel qu'il est saisi dans son panneau. */
    public record Content(String title, String description, Kind kind, boolean required, Integer dueOffsetDays,
                          DeliverableFormat deliverableFormat, UUID documentTemplateId) {
    }

    @Column(name = "step_id", nullable = false)
    private UUID stepId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "mediumtext")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;

    @Column(nullable = false)
    private boolean required;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "due_offset_days")
    private Integer dueOffsetDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "deliverable_format")
    private DeliverableFormat deliverableFormat;

    @Column(name = "document_template_id")
    private UUID documentTemplateId;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(nullable = false)
    private int position;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** Ressource de la bibliothèque jointe (la structure est répétée pour les clés composites). */
    @Embeddable
    public record AttachedResource(@Column(name = "resource_id", nullable = false) UUID resourceId,
                                   @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    /** Chargées avec les activités, en une requête par liste (jamais une par activité). */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "activity_resource", joinColumns = @JoinColumn(name = "activity_id"))
    private Set<AttachedResource> resources = new HashSet<>();

    protected Activity() {
    }

    public Activity(UUID stepId, Content content, int position) {
        this.stepId = stepId;
        this.position = position;
        apply(content);
    }

    public void apply(Content content) {
        this.title = content.title();
        this.description = content.description();
        this.kind = content.kind();
        this.required = content.required();
        this.dueOffsetDays = content.dueOffsetDays();
        this.deliverableFormat = content.deliverableFormat();
        this.documentTemplateId = content.deliverableFormat() == DeliverableFormat.DOCUMENT ? content.documentTemplateId() : null;
    }

    public Content content() {
        return new Content(title, description, kind, required, dueOffsetDays, deliverableFormat, documentTemplateId);
    }

    public void moveTo(UUID stepId) { this.stepId = stepId; }
    public void delete(Instant at) { this.deletedAt = at; }
    public void restore() { this.deletedAt = null; }
    public boolean isDeleted() { return deletedAt != null; }

    @Override public int getPosition() { return position; }
    @Override public void setPosition(int position) { this.position = position; }

    public UUID getStepId() { return stepId; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public Kind getKind() { return kind; }
    public boolean isRequired() { return required; }
    public Integer getDueOffsetDays() { return dueOffsetDays; }
    public DeliverableFormat getDeliverableFormat() { return deliverableFormat; }
    public UUID getDocumentTemplateId() { return documentTemplateId; }
    /** Ressources jointes (identifiants), sans ordre particulier. */
    public Set<UUID> resourceIds() {
        return resources.stream().map(AttachedResource::resourceId).collect(Collectors.toUnmodifiableSet());
    }

    /** Remplace les ressources jointes. */
    public void attachResources(Collection<UUID> resourceIds, UUID organizationId) {
        resources.clear();
        resourceIds.forEach(id -> resources.add(new AttachedResource(id, organizationId)));
    }
}
