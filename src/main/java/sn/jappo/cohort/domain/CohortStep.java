package sn.jappo.cohort.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** Copie d'une étape du programme pour une cohorte, avec un lien vers son étape d'origine (§ 6.3). */
@Entity
@Table(name = "cohort_step")
public class CohortStep extends TenantEntity {

    @Column(name = "cohort_id", nullable = false, updatable = false)
    private UUID cohortId;

    @Column(name = "source_step_id", nullable = false, updatable = false)
    private UUID sourceStepId;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(nullable = false)
    private int position;

    @Column(name = "detached_at")
    private Instant detachedAt;

    protected CohortStep() {
    }

    public CohortStep(UUID cohortId, UUID sourceStepId, String title, String description, int position) {
        this.cohortId = cohortId;
        this.sourceStepId = sourceStepId;
        this.title = title;
        this.description = description;
        this.position = position;
    }

    public UUID getCohortId() { return cohortId; }
    public UUID getSourceStepId() { return sourceStepId; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public int getPosition() { return position; }
    public Instant getDetachedAt() { return detachedAt; }
}
