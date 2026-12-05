package sn.jappo.cohort.domain;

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
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Positioned;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Activité du contenu d'une cohorte : copiée du programme (PROGRAM), propre à la cohorte (COHORT),
 * ou ponctuelle pour un projet (ENROLLMENT). Son échéance effective : la date ajustée à la main si
 * elle existe, sinon le début de la cohorte + N jours.
 */
@Entity
@Table(name = "cohort_activity")
public class CohortActivity extends TenantEntity implements Positioned {

    public enum Origin { PROGRAM, COHORT, ENROLLMENT }

    @Column(name = "cohort_id", nullable = false, updatable = false)
    private UUID cohortId;

    @Column(name = "cohort_step_id", nullable = false)
    private UUID cohortStepId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Origin origin;

    @Column(name = "source_activity_id", updatable = false)
    private UUID sourceActivityId;

    @Column(name = "enrollment_id", updatable = false)
    private UUID enrollmentId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "mediumtext")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Activity.Kind kind;

    @Column(nullable = false)
    private boolean required;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "due_offset_days")
    private Integer dueOffsetDays;

    @Column(name = "due_date_override")
    private LocalDate dueDateOverride;

    @Enumerated(EnumType.STRING)
    @Column(name = "deliverable_format")
    private Activity.DeliverableFormat deliverableFormat;

    @Column(name = "document_template_id")
    private UUID documentTemplateId;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(nullable = false)
    private int position;

    @Column(name = "detached_at")
    private Instant detachedAt;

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
    @CollectionTable(name = "cohort_activity_resource", joinColumns = @JoinColumn(name = "cohort_activity_id"))
    private Set<AttachedResource> resources = new HashSet<>();

    protected CohortActivity() {
    }

    /** Copie d'une activité du programme, au lancement de la cohorte. */
    public static CohortActivity copyOf(Activity source, UUID cohortId, UUID cohortStepId) {
        CohortActivity a = new CohortActivity();
        a.cohortId = cohortId;
        a.cohortStepId = cohortStepId;
        a.origin = Origin.PROGRAM;
        a.sourceActivityId = source.getId();
        a.title = source.getTitle();
        a.description = source.getDescription();
        a.kind = source.getKind();
        a.required = source.isRequired();
        a.dueOffsetDays = source.getDueOffsetDays();
        a.deliverableFormat = source.getDeliverableFormat();
        a.documentTemplateId = source.getDocumentTemplateId();
        a.position = source.getPosition();
        a.attachResources(source.resourceIds(), source.getOrganizationId());
        return a;
    }

    /**
     * Activité ajoutée dans la cohorte : pour toute la cohorte (COHORT), ou ponctuelle pour un seul
     * projet (ENROLLMENT, avec sa participation). Placée hors plage, le temps d'être rangée.
     */
    public static CohortActivity added(UUID cohortId, UUID cohortStepId, UUID enrollmentId, Activity.Content content,
                                       LocalDate dueDateOverride, int position) {
        CohortActivity a = new CohortActivity();
        a.cohortId = cohortId;
        a.cohortStepId = cohortStepId;
        a.origin = enrollmentId == null ? Origin.COHORT : Origin.ENROLLMENT;
        a.enrollmentId = enrollmentId;
        a.position = position;
        a.apply(content, dueDateOverride);
        return a;
    }

    /** Contenu complet (activités ajoutées dans la cohorte seulement ; l'appelant le vérifie). */
    public void apply(Activity.Content content, LocalDate dueDateOverride) {
        this.title = content.title();
        this.description = content.description();
        this.kind = content.kind();
        this.required = content.required();
        this.dueOffsetDays = content.dueOffsetDays();
        this.dueDateOverride = dueDateOverride;
        this.deliverableFormat = content.deliverableFormat();
        this.documentTemplateId = content.deliverableFormat() == Activity.DeliverableFormat.DOCUMENT ? content.documentTemplateId() : null;
    }

    /** Ajoutée dans la cohorte (et non copiée du programme) : elle se modifie et se supprime. */
    public boolean isAdded() { return origin != Origin.PROGRAM; }

    public void moveTo(UUID cohortStepId) { this.cohortStepId = cohortStepId; }

    public void delete(Instant at) { this.deletedAt = at; }

    public void restore() { this.deletedAt = null; }

    /** Échéance effective, ou null si l'activité n'en a pas. */
    public LocalDate dueDate(LocalDate cohortStart) {
        if (dueDateOverride != null) return dueDateOverride;
        return dueOffsetDays == null ? null : cohortStart.plusDays(dueOffsetDays);
    }

    public void overrideDueDate(LocalDate date) { this.dueDateOverride = date; }

    /** Visible pour cette participation : tout le contenu commun, et ses seules activités ponctuelles. */
    public boolean appliesTo(UUID enrollment) {
        return origin != Origin.ENROLLMENT || enrollmentId.equals(enrollment);
    }

    public boolean isLive() { return deletedAt == null; }

    public UUID getCohortId() { return cohortId; }
    public UUID getCohortStepId() { return cohortStepId; }
    public Origin getOrigin() { return origin; }
    public UUID getSourceActivityId() { return sourceActivityId; }
    public UUID getEnrollmentId() { return enrollmentId; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public Activity.Kind getKind() { return kind; }
    public boolean isRequired() { return required; }
    public Integer getDueOffsetDays() { return dueOffsetDays; }
    public LocalDate getDueDateOverride() { return dueDateOverride; }
    public Activity.DeliverableFormat getDeliverableFormat() { return deliverableFormat; }
    public UUID getDocumentTemplateId() { return documentTemplateId; }
    @Override public int getPosition() { return position; }
    @Override public void setPosition(int position) { this.position = position; }
    public Instant getDetachedAt() { return detachedAt; }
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
