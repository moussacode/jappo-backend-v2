package sn.jappo.cohort.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.FetchType;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Projet accompagné ; son statut est celui de sa dernière participation (jamais stocké). */
@Entity
@Table(name = "project")
public class Project extends TenantEntity {

    @Embeddable
    public record Holder(@Column(name = "member_id", nullable = false) UUID memberId,
                         @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    @Column(nullable = false, length = 150)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    @Column(length = 100)
    private String sector;

    /** Petite liste, lue avec la cohorte ou le projet (les réponses la citent toujours). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "project_holder", joinColumns = @JoinColumn(name = "project_id"))
    private Set<Holder> holders = new HashSet<>();

    protected Project() {
    }

    public Project(String name, UUID holderMemberId, UUID organizationId) {
        this.name = name;
        this.holders.add(new Holder(holderMemberId, organizationId));
    }

    public Set<UUID> holderIds() {
        return holders.stream().map(Holder::memberId).collect(Collectors.toUnmodifiableSet());
    }

    public boolean isHeldBy(UUID memberId) {
        return holders.stream().anyMatch(h -> h.memberId().equals(memberId));
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getSector() { return sector; }
}
