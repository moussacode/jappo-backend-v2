package sn.jappo.cohort.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.FetchType;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Cohorte : un groupe de projets qui suit un programme, avec ses dates et ses coachs
 * (docs/produit.md, § 6.4). Son statut se calcule (à venir, en cours, terminée), il n'est pas stocké.
 */
@Entity
@Table(name = "cohort")
public class Cohort extends TenantEntity {

    public enum Status { UPCOMING, IN_PROGRESS, CLOSED }

    @Embeddable
    public record Facilitator(@Column(name = "member_id", nullable = false) UUID memberId,
                              @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    @Column(name = "program_id", nullable = false, updatable = false)
    private UUID programId;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "planned_end_date", nullable = false)
    private LocalDate plannedEndDate;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "closed_by_member_id")
    private UUID closedByMemberId;

    @Version
    @Column(nullable = false)
    private int version;

    /** Petite liste, lue avec la cohorte ou le projet (les réponses la citent toujours). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "cohort_facilitator", joinColumns = @JoinColumn(name = "cohort_id"))
    private Set<Facilitator> facilitators = new HashSet<>();

    protected Cohort() {
    }

    public Cohort(UUID programId, String name, LocalDate startDate, LocalDate plannedEndDate) {
        this.programId = programId;
        this.name = name;
        this.startDate = startDate;
        this.plannedEndDate = plannedEndDate;
    }

    /** `today` : la date du jour dans le fuseau de la structure. */
    public Status status(LocalDate today) {
        if (closedAt != null) return Status.CLOSED;
        return today.isBefore(startDate) ? Status.UPCOMING : Status.IN_PROGRESS;
    }

    public void update(String name, LocalDate startDate, LocalDate plannedEndDate) {
        this.name = name;
        this.startDate = startDate;
        this.plannedEndDate = plannedEndDate;
    }

    public void replaceFacilitators(Set<UUID> memberIds, UUID organizationId) {
        facilitators.clear();
        memberIds.forEach(id -> facilitators.add(new Facilitator(id, organizationId)));
    }

    public boolean hasFacilitator(UUID memberId) {
        return facilitators.stream().anyMatch(f -> f.memberId().equals(memberId));
    }

    public Set<UUID> facilitatorIds() {
        return facilitators.stream().map(Facilitator::memberId).collect(Collectors.toUnmodifiableSet());
    }

    public void close(UUID memberId, Instant at) {
        this.closedAt = at;
        this.closedByMemberId = memberId;
    }

    public boolean isClosed() { return closedAt != null; }
    public UUID getProgramId() { return programId; }
    public String getName() { return name; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getPlannedEndDate() { return plannedEndDate; }
    public Instant getClosedAt() { return closedAt; }
    public int getVersion() { return version; }
}
