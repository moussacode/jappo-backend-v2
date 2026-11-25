package sn.jappo.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortStepRepository;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cohortes de démonstration de la Fabrique 360 (docs/produit.md, § 9.3, simplifié) :
 * Pré-incubation « Cohorte 2026-B » en cours avec 5 projets, « Cohorte 2027-A » à venir,
 * Incubation « Cohorte 2026 » en cours. Profil dev ; ne fait rien si la structure a des cohortes.
 */
@Component
@Profile("dev")
@Order(30)
public class DevCohortSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevCohortSeeder.class);

    /** Entrepreneur → nom de son projet. */
    private static final Map<String, String> PROJECTS = Map.of(
            "fatou.ndiaye@fabrique360.test", "AgriFresh",
            "cheikh.diop@fabrique360.test", "SunuPay",
            "ndeye.sarr@fabrique360.test", "Teranga Santé",
            "moussa.ba@fabrique360.test", "EcoBriques",
            "aminata.kane@fabrique360.test", "Kër Couture");

    private final OrganizationRepository organizations;
    private final UserAccountRepository users;
    private final MemberRepository members;
    private final ProgramRepository programs;
    private final CohortRepository cohortRepository;
    private final CohortActivityRepository cohortActivities;
    private final CohortStepRepository cohortSteps;
    private final CohortService cohorts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public DevCohortSeeder(OrganizationRepository organizations, UserAccountRepository users, MemberRepository members,
                           ProgramRepository programs, CohortRepository cohortRepository, CohortActivityRepository cohortActivities,
                           CohortStepRepository cohortSteps,
                           CohortService cohorts, PlatformTransactionManager transactionManager,
                           Clock clock) {
        this.organizations = organizations;
        this.users = users;
        this.members = members;
        this.programs = programs;
        this.cohortRepository = cohortRepository;
        this.cohortActivities = cohortActivities;
        this.cohortSteps = cohortSteps;
        this.cohorts = cohorts;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        organizations.findBySlug("fabrique-360").ifPresent(org -> TenantContext.callAs(org.getId(), () -> transaction.execute(s -> {
            if (!cohortRepository.findAllByOrderByStartDateDesc().isEmpty()) return null;
            Program pre = program("Pré-incubation");
            Program inc = program("Incubation");
            if (pre == null || inc == null) return null;
            Member admin = member("awa.diallo@fabrique360.test");
            UUID ibrahima = member("ibrahima.ndiaye@fabrique360.test").getId();
            UUID mariama = member("mariama.ba@fabrique360.test").getId();
            UUID pape = member("pape.sarr@fabrique360.test").getId();
            CurrentMember as = new CurrentMember(admin.getId(), org.getId(), admin.getUserId(), MemberRole.ADMIN);
            LocalDate today = cohorts.today();

            Cohort b = cohorts.launch(as, pre.getId(), "Cohorte 2026-B", today.minusDays(45), today.plusDays(60), Set.of(ibrahima, mariama));
            cohorts.launch(as, pre.getId(), "Cohorte 2027-A", today.plusDays(30), today.plusDays(150), Set.of(pape));
            cohorts.launch(as, inc.getId(), "Cohorte 2026", today.minusDays(20), today.plusDays(160), Set.of(ibrahima));

            // Les entrepreneurs rejoignent la 2026-B ; quelques ateliers sont déjà faits.
            // Activités sans livrable, dans l'ordre du parcours (étape, puis position dans l'étape).
            Map<UUID, Integer> stepOrder = cohortSteps.findAllByCohortIdOrderByPosition(b.getId()).stream()
                    .collect(java.util.stream.Collectors.toMap(s2 -> s2.getId(), s2 -> s2.getPosition()));
            List<CohortActivity> workshops = cohortActivities.findAllByCohortIdAndDeletedAtIsNullOrderByPosition(b.getId()).stream()
                    .filter(a -> a.getDeliverableFormat() == null)
                    .sorted(java.util.Comparator.comparing((CohortActivity a) -> stepOrder.get(a.getCohortStepId()))
                            .thenComparingInt(CohortActivity::getPosition))
                    .toList();
            int i = 0;
            for (Map.Entry<String, String> entry : PROJECTS.entrySet().stream().sorted(Map.Entry.comparingByValue()).toList()) {
                Member participant = member(entry.getKey());
                Enrollment enrollment = cohorts.enroll(participant.getId(), b.getId(), entry.getValue(), "");
                for (int w = 0; w < Math.min(workshops.size(), 2 - i % 3); w++) {
                    enrollment.complete(workshops.get(w).getId(), ibrahima, clock.instant().minus(Duration.ofDays(30 - 5L * i)), org.getId());
                }
                i++;
            }
            log.info("[démo] 3 cohortes et 5 projets créés pour la Fabrique 360.");
            return null;
        })));
    }

    private Program program(String title) {
        return programs.findAllByDeletedAtIsNull().stream().filter(p -> p.getTitle().equals(title)).findFirst().orElse(null);
    }

    private Member member(String email) {
        return users.findByEmail(email).flatMap(u -> members.findByUserId(u.getId())).orElseThrow();
    }
}
