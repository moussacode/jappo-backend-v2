package sn.jappo.organization.app;

import org.springframework.stereotype.Component;
import sn.jappo.auth.app.AccountMemberships;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.tenant.SystemScope;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Les structures d'une personne, pour le module auth (auth.app.AccountMemberships). */
@Component
class MembershipsForAccount implements AccountMemberships {

    private final MemberRepository members;
    private final OrganizationRepository organizations;
    private final SystemScope systemScope;

    MembershipsForAccount(MemberRepository members, OrganizationRepository organizations, SystemScope systemScope) {
        this.members = members;
        this.organizations = organizations;
        this.systemScope = systemScope;
    }

    /** Lecture transverse à toutes les structures de la personne : sous SystemScope. */
    @Override
    public List<Membership> activeMemberships(UUID userId) {
        List<Member> memberships = systemScope.call(() -> members.findAllByUserIdAndRemovedAtIsNull(userId));
        Map<UUID, Organization> orgs = organizations.findAllById(memberships.stream().map(Member::getOrganizationId).toList())
                .stream().filter(o -> !o.isSuspended())
                .collect(Collectors.toMap(Organization::getId, Function.identity()));
        return memberships.stream()
                .filter(m -> orgs.containsKey(m.getOrganizationId()))
                .map(m -> {
                    Organization o = orgs.get(m.getOrganizationId());
                    return new Membership(o.getId(), o.getName(), o.getSlug(), m.getId(), m.getRole(), o.getLogoFileId() != null,
                            o.getType() == null ? null : o.getType().name());
                })
                .sorted(Comparator.comparing(Membership::organizationName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }
}
