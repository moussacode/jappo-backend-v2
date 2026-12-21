package sn.jappo.organization.app;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;

import java.time.Clock;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Membres de la structure active : liste, rôle, retrait. Une structure garde toujours un admin. */
@Service
public class MemberService {

    public record MemberView(Member member, UserAccount user) {
    }

    private final MemberRepository members;
    private final UserAccountRepository users;
    private final OrganizationPolicy policy;
    private final Clock clock;

    public MemberService(MemberRepository members, UserAccountRepository users, OrganizationPolicy policy, Clock clock) {
        this.members = members;
        this.users = users;
        this.policy = policy;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<MemberView> list(CurrentMember current, MemberRole role, String query, Pageable pageable) {
        Collection<MemberRole> visible = policy.visibleRoles(current);
        Collection<MemberRole> roles = role == null ? visible : visible.contains(role) ? EnumSet.of(role) : EnumSet.noneOf(MemberRole.class);
        if (roles.isEmpty()) return Page.empty(pageable);
        String q = query == null || query.isBlank() ? null : "%" + query.strip().toLowerCase(Locale.ROOT) + "%";
        Page<Member> page = members.search(roles, q, pageable);
        Map<UUID, UserAccount> accounts = users.findAllById(page.map(Member::getUserId).getContent()).stream()
                .collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        return page.map(m -> new MemberView(m, accounts.get(m.getUserId())));
    }

    /**
     * La personne derrière un membre de la structure (pour sa photo) : tout membre voit les
     * autres, comme leur nom sur un projet ou dans une conversation. Hors de la structure : 404.
     */
    @Transactional(readOnly = true)
    public UUID userIdOf(UUID memberId) {
        return members.findById(memberId).map(Member::getUserId).orElseThrow(ApiException::notFound);
    }

    @Transactional(readOnly = true)
    public MemberView get(CurrentMember current, UUID memberId) {
        Member member = members.findById(memberId)
                .filter(m -> m.isActive() && policy.visibleRoles(current).contains(m.getRole()))
                .orElseThrow(ApiException::notFound);
        return new MemberView(member, users.findById(member.getUserId()).orElseThrow(ApiException::notFound));
    }

    @Transactional
    public MemberView changeRole(CurrentMember current, UUID memberId, MemberRole role) {
        Member member = activeMember(memberId);
        if (member.getRole() == MemberRole.ADMIN && role != MemberRole.ADMIN) ensureAnotherAdmin();
        member.changeRole(role);
        return new MemberView(member, users.findById(member.getUserId()).orElseThrow(ApiException::notFound));
    }

    /** Retire le membre : il perd l'accès ; ce qu'il a produit reste, avec la mention « ancien membre ». */
    @Transactional
    public void remove(CurrentMember current, UUID memberId) {
        Member member = activeMember(memberId);
        if (member.getRole() == MemberRole.ADMIN) ensureAnotherAdmin();
        member.remove(clock.instant());
    }

    private Member activeMember(UUID memberId) {
        return members.findById(memberId).filter(Member::isActive).orElseThrow(ApiException::notFound);
    }

    private void ensureAnotherAdmin() {
        if (members.countByRoleAndRemovedAtIsNull(MemberRole.ADMIN) <= 1) {
            throw ApiException.conflict("LAST_ADMIN", "error.member.lastAdmin");
        }
    }
}
