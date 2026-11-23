package sn.jappo.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.organization.domain.Invitation;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.InvitationRepository;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.shared.security.SecureTokens;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Données de démonstration (profil dev uniquement, jamais en production) : la structure
 * Fabrique 360 du cas de référence (docs/produit.md, § 9), ses membres et deux invitations
 * en attente. Les programmes, cohortes et projets s'ajouteront avec leurs modules.
 * Idempotent : ne fait rien si la structure existe déjà.
 */
@Component
@Profile("dev")
@Order(10)
public class DevDataSeeder implements ApplicationRunner {

    /** Mot de passe commun des comptes de démonstration (affiché au démarrage, profil dev). */
    static final String DEMO_PASSWORD = "Fabrique-360-demo";

    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);

    private record Person(String email, String firstName, String lastName, MemberRole role) {
    }

    private static final List<Person> PEOPLE = List.of(
            new Person("awa.diallo@fabrique360.test", "Awa", "Diallo", MemberRole.ADMIN),
            new Person("ibrahima.ndiaye@fabrique360.test", "Ibrahima", "Ndiaye", MemberRole.FACILITATOR),
            new Person("mariama.ba@fabrique360.test", "Mariama", "Ba", MemberRole.FACILITATOR),
            new Person("pape.sarr@fabrique360.test", "Pape", "Sarr", MemberRole.FACILITATOR),
            new Person("fatou.ndiaye@fabrique360.test", "Fatou", "Ndiaye", MemberRole.PARTICIPANT),
            new Person("cheikh.diop@fabrique360.test", "Cheikh", "Diop", MemberRole.PARTICIPANT),
            new Person("ndeye.sarr@fabrique360.test", "Ndèye", "Sarr", MemberRole.PARTICIPANT),
            new Person("moussa.ba@fabrique360.test", "Moussa", "Ba", MemberRole.PARTICIPANT),
            new Person("aminata.kane@fabrique360.test", "Aminata", "Kane", MemberRole.PARTICIPANT));

    private final UserAccountRepository users;
    private final MemberRepository members;
    private final InvitationRepository invitations;
    private final OrganizationService organizations;
    private final PasswordEncoder encoder;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public DevDataSeeder(UserAccountRepository users, MemberRepository members, InvitationRepository invitations,
                         OrganizationService organizations, PasswordEncoder encoder,
                         PlatformTransactionManager transactionManager, Clock clock) {
        this.users = users;
        this.members = members;
        this.invitations = invitations;
        this.organizations = organizations;
        this.encoder = encoder;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.existsByEmail(PEOPLE.getFirst().email())) return;
        String hash = encoder.encode(DEMO_PASSWORD);
        List<UserAccount> accounts = transaction.execute(s -> PEOPLE.stream().map(p -> {
            UserAccount u = new UserAccount(p.email(), p.firstName(), p.lastName());
            u.setPasswordHash(hash);
            u.markEmailVerified(clock.instant());
            return users.save(u);
        }).toList());

        Organization fabrique = organizations.createWithAdmin("Fabrique 360", accounts.getFirst().getId());
        TenantContext.callAs(fabrique.getId(), () -> transaction.execute(s -> {
            Member admin = members.findByUserId(accounts.getFirst().getId()).orElseThrow();
            for (int i = 1; i < PEOPLE.size(); i++) {
                members.save(new Member(accounts.get(i).getId(), PEOPLE.get(i).role(), clock.instant()));
            }
            for (String email : List.of("khadija.fall@exemple.test", "ousmane.sy@exemple.test")) {
                invitations.save(new Invitation(email, MemberRole.PARTICIPANT, null, admin.getId(),
                        SecureTokens.hash(SecureTokens.generate()), clock.instant().plus(Duration.ofDays(7))));
            }
            return null;
        }));
        log.info("[démo] Fabrique 360 créée. Comptes ({}) : {}", DEMO_PASSWORD,
                PEOPLE.stream().map(p -> p.email() + " (" + p.role() + ")").toList());
    }
}
