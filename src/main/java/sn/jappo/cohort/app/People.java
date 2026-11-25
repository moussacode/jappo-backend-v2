package sn.jappo.cohort.app;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Noms des membres cités par une cohorte ou un projet (coachs, porteurs). Une personne qui voit la
 * cohorte voit le nom de ses coachs et des porteurs de ses projets, même sans pouvoir lister les membres.
 */
@Component
public class People {

    public record Person(UUID memberId, String firstName, String lastName) {
    }

    private final MemberRepository members;
    private final UserAccountRepository users;

    public People(MemberRepository members, UserAccountRepository users) {
        this.members = members;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public Map<UUID, Person> of(Collection<UUID> memberIds) {
        if (memberIds.isEmpty()) return Map.of();
        Map<UUID, Member> byId = members.findAllById(memberIds).stream().collect(Collectors.toMap(Member::getId, Function.identity()));
        Map<UUID, UserAccount> accounts = users.findAllById(byId.values().stream().map(Member::getUserId).toList()).stream()
                .collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        return byId.values().stream().collect(Collectors.toMap(Member::getId, m -> {
            UserAccount u = accounts.get(m.getUserId());
            return u == null ? new Person(m.getId(), "Ancien", "membre") : new Person(m.getId(), u.getFirstName(), u.getLastName());
        }));
    }
}
