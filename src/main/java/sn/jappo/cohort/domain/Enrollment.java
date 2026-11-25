package sn.jappo.cohort.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Participation d'un projet à une cohorte (docs/produit.md, § 6.5). En cours tant qu'elle n'a pas
 * d'issue ; un projet n'a qu'une participation en cours (contrainte de la base). Les activités sans
 * livrable marquées faites sont une simple collection (table activity_completion).
 */
@Entity
@Table(name = "enrollment")
public class Enrollment extends TenantEntity {

    /** Issue d'une participation terminée. « Promu » = COMPLETED + participation suivante. */
    public enum Outcome { COMPLETED, ON_HOLD, DROPPED }

    /** Statut affiché : en cours, ou l'issue (avec « promu »). */
    public enum Status { IN_PROGRESS, COMPLETED, PROMOTED, ON_HOLD, DROPPED }

    @Embeddable
    public record Completion(@Column(name = "cohort_activity_id", nullable = false) UUID cohortActivityId,
                             @Column(name = "completed_by_member_id", nullable = false) UUID completedByMemberId,
                             @Column(name = "completed_at", nullable = false) Instant completedAt,
                             @Column(name = "cohort_id", nullable = false) UUID cohortId,
                             @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "cohort_id", nullable = false, updatable = false)
    private UUID cohortId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Enumerated(EnumType.STRING)
    private Outcome outcome;

    @Column(name = "outcome_reason", columnDefinition = "text")
    private String outcomeReason;

    @Column(name = "ended_by_member_id")
    private UUID endedByMemberId;

    @Column(name = "promoted_to_enrollment_id")
    private UUID promotedToEnrollmentId;

    @ElementCollection
    @CollectionTable(name = "activity_completion", joinColumns = @JoinColumn(name = "enrollment_id"))
    private Set<Completion> completions = new HashSet<>();

    protected Enrollment() {
    }

    public Enrollment(UUID projectId, UUID cohortId, Instant startedAt) {
        this.projectId = projectId;
        this.cohortId = cohortId;
        this.startedAt = startedAt;
    }

    public boolean isActive() { return endedAt == null; }

    public Status status() {
        if (endedAt == null) return Status.IN_PROGRESS;
        return switch (outcome) {
            case COMPLETED -> promotedToEnrollmentId != null ? Status.PROMOTED : Status.COMPLETED;
            case ON_HOLD -> Status.ON_HOLD;
            case DROPPED -> Status.DROPPED;
        };
    }

    public void end(Outcome outcome, String reason, UUID byMemberId, Instant at) {
        this.outcome = outcome;
        this.outcomeReason = reason;
        this.endedByMemberId = byMemberId;
        this.endedAt = at;
    }

    public void promotedTo(UUID enrollmentId) { this.promotedToEnrollmentId = enrollmentId; }

    public Optional<Completion> completion(UUID cohortActivityId) {
        return completions.stream().filter(c -> c.cohortActivityId().equals(cohortActivityId)).findFirst();
    }

    public void complete(UUID cohortActivityId, UUID byMemberId, Instant at, UUID organizationId) {
        if (completion(cohortActivityId).isEmpty()) {
            completions.add(new Completion(cohortActivityId, byMemberId, at, cohortId, organizationId));
        }
    }

    public void uncomplete(UUID cohortActivityId) {
        completions.removeIf(c -> c.cohortActivityId().equals(cohortActivityId));
    }

    public Set<Completion> getCompletions() { return completions; }
    public UUID getProjectId() { return projectId; }
    public UUID getCohortId() { return cohortId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getEndedAt() { return endedAt; }
    public Outcome getOutcome() { return outcome; }
    public String getOutcomeReason() { return outcomeReason; }
    public UUID getPromotedToEnrollmentId() { return promotedToEnrollmentId; }
}
