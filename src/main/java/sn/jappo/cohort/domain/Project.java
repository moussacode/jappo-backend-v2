package sn.jappo.cohort.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import sn.jappo.shared.domain.TenantEntity;
import sn.jappo.shared.error.ApiException;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Projet accompagné ; son statut est celui de sa dernière participation (jamais stocké). Sa fiche
 * (nom, accroche, description, secteur, ville, site, logo) est tenue par ses porteurs et l'admin.
 * Un projet a toujours au moins un porteur.
 */
@Entity
@Table(name = "project")
public class Project extends TenantEntity {

    @Embeddable
    public record Holder(@Column(name = "member_id", nullable = false) UUID memberId,
                         @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    /** Champs de la fiche, modifiés ensemble. */
    public record Profile(String name, String tagline, String description, String sector, String city, String website) {
    }

    @Column(nullable = false, length = 150)
    private String name;

    @Column(length = 200)
    private String tagline;

    @Column(columnDefinition = "text")
    private String description;

    @Column(length = 100)
    private String sector;

    @Column(length = 100)
    private String city;

    @Column(length = 2048)
    private String website;

    @Column(name = "logo_file_id")
    private UUID logoFileId;

    @Version
    @Column(nullable = false)
    private int version;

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

    public void update(Profile p) {
        this.name = p.name();
        this.tagline = p.tagline();
        this.description = p.description();
        this.sector = p.sector();
        this.city = p.city();
        this.website = p.website();
    }

    public void setLogo(UUID fileId) {
        this.logoFileId = fileId;
    }

    public void addHolder(UUID memberId, UUID organizationId) {
        if (!isHeldBy(memberId)) holders.add(new Holder(memberId, organizationId));
    }

    /** Retire un porteur ; le dernier ne peut pas partir. */
    public void removeHolder(UUID memberId) {
        if (!isHeldBy(memberId)) throw ApiException.notFound();
        if (holders.size() == 1) {
            throw ApiException.conflict("LAST_HOLDER", "Un projet garde toujours au moins un porteur.");
        }
        holders.removeIf(h -> h.memberId().equals(memberId));
    }

    public Set<UUID> holderIds() {
        return holders.stream().map(Holder::memberId).collect(Collectors.toUnmodifiableSet());
    }

    public boolean isHeldBy(UUID memberId) {
        return holders.stream().anyMatch(h -> h.memberId().equals(memberId));
    }

    public String getName() { return name; }
    public String getTagline() { return tagline; }
    public String getDescription() { return description; }
    public String getSector() { return sector; }
    public String getCity() { return city; }
    public String getWebsite() { return website; }
    public UUID getLogoFileId() { return logoFileId; }
    public int getVersion() { return version; }
}
