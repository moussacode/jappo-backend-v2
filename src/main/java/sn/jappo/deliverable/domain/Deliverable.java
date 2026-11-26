package sn.jappo.deliverable.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.shared.domain.TenantEntity;
import sn.jappo.shared.error.ApiException;

import java.util.Set;
import java.util.UUID;

/**
 * Livrable d'un projet pour une activité de sa cohorte (docs/produit.md, § 6.7). Il ne porte que
 * son statut ; le contenu est dans ses versions. Les transitions sont celles du tableau de la doc :
 * toute autre est refusée (409 INVALID_TRANSITION).
 */
@Entity
@Table(name = "deliverable")
public class Deliverable extends TenantEntity {

    @Column(name = "cohort_id", nullable = false, updatable = false)
    private UUID cohortId;

    @Column(name = "enrollment_id", nullable = false, updatable = false)
    private UUID enrollmentId;

    @Column(name = "cohort_activity_id", nullable = false, updatable = false)
    private UUID cohortActivityId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeliverableStatus status = DeliverableStatus.TO_SUBMIT;

    @Version
    @Column(nullable = false)
    private int version;

    protected Deliverable() {
    }

    public Deliverable(UUID cohortId, UUID enrollmentId, UUID cohortActivityId) {
        this.cohortId = cohortId;
        this.enrollmentId = enrollmentId;
        this.cohortActivityId = cohortActivityId;
    }

    public boolean canBeSubmitted() {
        return status == DeliverableStatus.TO_SUBMIT || status == DeliverableStatus.CHANGES_REQUESTED;
    }

    /** Rendre : À rendre ou À corriger → Rendu. */
    public void submitted() {
        if (!canBeSubmitted()) {
            throw invalid(status == DeliverableStatus.SUBMITTED
                    ? "Ce livrable attend déjà le retour du coach." : "Ce livrable est validé : il ne se rend plus.");
        }
        status = DeliverableStatus.SUBMITTED;
    }

    /** Demander une correction : Rendu → À corriger. */
    public void changesRequested() {
        require(Set.of(DeliverableStatus.SUBMITTED), "Seul un livrable rendu peut recevoir une demande de correction.");
        status = DeliverableStatus.CHANGES_REQUESTED;
    }

    /** Valider : Rendu → Validé. */
    public void approved() {
        require(Set.of(DeliverableStatus.SUBMITTED), "Seul un livrable rendu peut être validé.");
        status = DeliverableStatus.APPROVED;
    }

    /** Rouvrir : Validé → À corriger. */
    public void reopened() {
        require(Set.of(DeliverableStatus.APPROVED), "Seul un livrable validé peut être rouvert.");
        status = DeliverableStatus.CHANGES_REQUESTED;
    }

    private void require(Set<DeliverableStatus> allowed, String message) {
        if (!allowed.contains(status)) throw invalid(message);
    }

    private static ApiException invalid(String message) {
        return ApiException.conflict("INVALID_TRANSITION", message);
    }

    public UUID getCohortId() { return cohortId; }
    public UUID getEnrollmentId() { return enrollmentId; }
    public UUID getCohortActivityId() { return cohortActivityId; }
    public DeliverableStatus getStatus() { return status; }
    public int getVersion() { return version; }
}
