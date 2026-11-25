package sn.jappo.program.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Étape d'un programme, ordonnée par `position`. Supprimée : `deleted_at` (annulable) ; elle
 * libère alors sa position (colonne générée live_position, unique par programme).
 */
@Entity
@Table(name = "step")
public class Step extends TenantEntity implements Positioned {

    @Column(name = "program_id", nullable = false, updatable = false)
    private UUID programId;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(nullable = false)
    private int position;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Step() {
    }

    public Step(UUID programId, String title, String description, int position) {
        this.programId = programId;
        this.title = title;
        this.description = description;
        this.position = position;
    }

    public void update(String title, String description) {
        this.title = title;
        this.description = description;
    }

    public void delete(Instant at) { this.deletedAt = at; }
    public void restore() { this.deletedAt = null; }
    public boolean isDeleted() { return deletedAt != null; }

    @Override public int getPosition() { return position; }
    @Override public void setPosition(int position) { this.position = position; }

    public UUID getProgramId() { return programId; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public Instant getDeletedAt() { return deletedAt; }
}
