package sn.jappo.organization.app;

import org.springframework.stereotype.Component;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.OrganizationAccess;

import java.util.Optional;
import java.util.UUID;

/** Les adhésions pour la sécurité (shared.security.OrganizationAccess). */
@Component
class MembershipsForSecurity implements OrganizationAccess {

    private final MemberRepository members;
    private final OrganizationRepository organizations;

    MembershipsForSecurity(MemberRepository members, OrganizationRepository organizations) {
        this.members = members;
        this.organizations = organizations;
    }

    @Override
    public Optional<CurrentMember> activeMember(UUID userId, UUID organizationId) {
        // Le filtre de structure (TenantContext) limite la recherche à cette structure
        return members.findByUserId(userId).filter(Member::isActive)
                .map(m -> new CurrentMember(m.getId(), organizationId, m.getUserId(), m.getRole()));
    }

    @Override
    public boolean isUnavailable(UUID organizationId) {
        return organizations.findById(organizationId).map(Organization::isSuspended).orElse(true);
    }
}
