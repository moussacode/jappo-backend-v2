package sn.jappo.auth.app;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.tenant.SystemScope;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** « Mon compte » : profil, structures de la personne, mot de passe. */
@Service
public class MeService {

    public record Membership(UUID organizationId, String organizationName, String organizationSlug, UUID memberId,
                             MemberRole role) {
    }

    public record Me(UserAccount user, List<Membership> memberships) {
    }

    private final UserAccountRepository users;
    private final MemberRepository members;
    private final OrganizationRepository organizations;
    private final SystemScope systemScope;
    private final PasswordEncoder encoder;
    private final PasswordPolicy passwordPolicy;
    private final RefreshTokenService refreshTokens;

    public MeService(UserAccountRepository users, MemberRepository members, OrganizationRepository organizations,
                     SystemScope systemScope, PasswordEncoder encoder, PasswordPolicy passwordPolicy,
                     RefreshTokenService refreshTokens) {
        this.users = users;
        this.members = members;
        this.organizations = organizations;
        this.systemScope = systemScope;
        this.encoder = encoder;
        this.passwordPolicy = passwordPolicy;
        this.refreshTokens = refreshTokens;
    }

    /** Le profil et la liste des structures actives (lecture transverse, sous SystemScope). */
    public Me me(UUID userId) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        List<Member> memberships = systemScope.call(() -> members.findAllByUserIdAndRemovedAtIsNull(userId));
        Map<UUID, Organization> orgs = organizations.findAllById(memberships.stream().map(Member::getOrganizationId).toList())
                .stream().filter(o -> !o.isSuspended())
                .collect(Collectors.toMap(Organization::getId, Function.identity()));
        List<Membership> result = memberships.stream()
                .filter(m -> orgs.containsKey(m.getOrganizationId()))
                .map(m -> {
                    Organization o = orgs.get(m.getOrganizationId());
                    return new Membership(o.getId(), o.getName(), o.getSlug(), m.getId(), m.getRole());
                })
                .sorted(Comparator.comparing(Membership::organizationName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new Me(user, result);
    }

    @Transactional
    public UserAccount rename(UUID userId, String firstName, String lastName) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        user.rename(firstName, lastName);
        return user;
    }

    /** Change le mot de passe et révoque toutes les autres sessions. */
    @Transactional
    public UserAccount changePassword(UUID userId, String currentPassword, String newPassword) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        if (user.getPasswordHash() == null || !encoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.invalid("currentPassword", "WRONG_PASSWORD", "Le mot de passe actuel est incorrect.");
        }
        passwordPolicy.check(newPassword, user.getEmail());
        user.setPasswordHash(encoder.encode(newPassword));
        user.revokeAllTokens();
        refreshTokens.revokeAll(userId);
        return user;
    }
}
