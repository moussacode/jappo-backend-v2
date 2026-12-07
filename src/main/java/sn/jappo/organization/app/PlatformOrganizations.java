package sn.jappo.organization.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.error.ApiException;

import java.time.Clock;
import java.util.UUID;

/**
 * Les structures vues par l'équipe de la plateforme (console) : suspendre, réactiver. Les droits et
 * le journal sont vérifiés et tenus par le module platform.
 */
@Service
public class PlatformOrganizations {

    private final OrganizationRepository organizations;
    private final Clock clock;

    public PlatformOrganizations(OrganizationRepository organizations, Clock clock) {
        this.organizations = organizations;
        this.clock = clock;
    }

    /** Suspend la structure et rend son nom (pour le journal). */
    @Transactional
    public String suspend(UUID organizationId) {
        Organization organization = organizations.findById(organizationId).orElseThrow(ApiException::notFound);
        organization.suspend(clock.instant());
        return organization.getName();
    }

    @Transactional
    public String reactivate(UUID organizationId) {
        Organization organization = organizations.findById(organizationId).orElseThrow(ApiException::notFound);
        organization.reactivate();
        return organization.getName();
    }
}
