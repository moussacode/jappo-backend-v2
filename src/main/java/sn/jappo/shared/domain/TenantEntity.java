package sn.jappo.shared.domain;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.annotations.TenantId;

import java.util.UUID;

/**
 * Entité appartenant à une structure. La colonne organization_id est gérée par Hibernate
 * (@TenantId) : renseignée à l'insertion, filtrée à chaque lecture (requêtes HQL et lecture
 * par identifiant). Les requêtes SQL natives ne sont pas filtrées : elles ne sont permises
 * que dans les paquets « read » (voir docs/modele-donnees.md, § 15.1).
 */
@MappedSuperclass
public abstract class TenantEntity extends BaseEntity {

    @TenantId
    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    public UUID getOrganizationId() {
        return organizationId;
    }
}
