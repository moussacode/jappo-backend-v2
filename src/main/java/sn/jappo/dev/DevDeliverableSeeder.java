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
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.deliverable.app.DeliverableService.Content;
import sn.jappo.deliverable.app.DeliverableService;
import sn.jappo.deliverable.domain.DeliverableRepositories.DeliverableRepository;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.tenant.TenantContext;

import java.util.Map;
import java.util.UUID;

/**
 * Livrables de démonstration dans la « Cohorte 2026-B » de la Fabrique 360 : un texte à relire,
 * une correction demandée avec un échange, un livrable validé, un Business Model Canvas rendu.
 * Profil dev ; ne fait rien si la structure a déjà des livrables.
 */
@Component
@Profile("dev")
@Order(40)
public class DevDeliverableSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDeliverableSeeder.class);

    private final OrganizationRepository organizations;
    private final UserAccountRepository users;
    private final MemberRepository members;
    private final CohortRepository cohorts;
    private final CohortActivityRepository activities;
    private final EnrollmentRepository enrollments;
    private final ProjectRepository projects;
    private final DeliverableRepository deliverables;
    private final DeliverableService service;
    private final TransactionTemplate transaction;

    public DevDeliverableSeeder(OrganizationRepository organizations, UserAccountRepository users, MemberRepository members,
                                CohortRepository cohorts, CohortActivityRepository activities, EnrollmentRepository enrollments,
                                ProjectRepository projects, DeliverableRepository deliverables, DeliverableService service,
                                PlatformTransactionManager transactionManager) {
        this.organizations = organizations;
        this.users = users;
        this.members = members;
        this.cohorts = cohorts;
        this.activities = activities;
        this.enrollments = enrollments;
        this.projects = projects;
        this.deliverables = deliverables;
        this.service = service;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        organizations.findBySlug("fabrique-360").ifPresent(org -> TenantContext.callAs(org.getId(), () -> transaction.execute(s -> {
            if (deliverables.count() > 0) return null;
            Cohort cohort = cohorts.findAllByOrderByStartDateDesc().stream()
                    .filter(c -> c.getName().equals("Cohorte 2026-B")).findFirst().orElse(null);
            if (cohort == null) return null;
            UUID problem = activity(cohort, "Formuler le problème");
            UUID bmc = activity(cohort, "Business Model Canvas v1");
            if (problem == null || bmc == null) return null;
            CurrentMember coach = as(org.getId(), "ibrahima.ndiaye@fabrique360.test", MemberRole.FACILITATOR);

            // AgriFresh : rendu, attend le retour du coach
            Enrollment agri = enrollment(cohort, "AgriFresh");
            CurrentMember fatou = as(org.getId(), "fatou.ndiaye@fabrique360.test", MemberRole.PARTICIPANT);
            if (agri != null) {
                service.submit(fatou, agri.getId(), problem, text("""
                        Les maraîchers de Thiès perdent jusqu'à 30 % de leur récolte faute de débouchés rapides vers Dakar.
                        Les restaurants, eux, peinent à trouver des légumes frais livrés à heure fixe."""), null);
            }

            // SunuPay : correction demandée, puis un échange dans le fil
            Enrollment sunu = enrollment(cohort, "SunuPay");
            CurrentMember cheikh = as(org.getId(), "cheikh.diop@fabrique360.test", MemberRole.PARTICIPANT);
            if (sunu != null) {
                service.submit(cheikh, sunu.getId(), problem, text("Les commerçants n'ont pas de moyen simple d'encaisser par mobile."), null);
                service.requestChanges(coach, sunu.getId(), problem,
                        "Bonne piste. Précisez la cible (quels commerçants, où ?) et chiffrez le problème avec vos entretiens.", null);
                service.comment(cheikh, sunu.getId(), problem, "Merci ! Je reprends avec les 12 entretiens du marché Sandaga.", null);
            }

            // Teranga Santé : validé
            Enrollment teranga = enrollment(cohort, "Teranga Santé");
            CurrentMember ndeye = as(org.getId(), "ndeye.sarr@fabrique360.test", MemberRole.PARTICIPANT);
            if (teranga != null) {
                service.submit(ndeye, teranga.getId(), problem, text("""
                        En zone rurale, 6 femmes enceintes sur 10 ne font pas les 4 consultations prénatales recommandées,
                        faute de rappels et de transport. Source : enquête menée dans 3 postes de santé de Kaolack."""), null);
                service.approve(coach, teranga.getId(), problem, "Problème clair, chiffré et sourcé. Bravo.");
            }

            // EcoBriques : Business Model Canvas rendu
            Enrollment eco = enrollment(cohort, "EcoBriques");
            CurrentMember moussa = as(org.getId(), "moussa.ba@fabrique360.test", MemberRole.PARTICIPANT);
            if (eco != null) {
                service.submit(moussa, eco.getId(), bmc, new Content(null, null, null, Map.of(
                        "value", "Des briques 30 % moins chères, faites de plastique recyclé et de sable.",
                        "segments", "Autoconstructeurs de la banlieue de Dakar ; petites entreprises du BTP.",
                        "channels", "Dépôts de quartier, WhatsApp, chantiers de démonstration.",
                        "revenues", "Vente au mille ; livraison payante.",
                        "partners", "Collecteurs de plastique, mairies, quincailleries.")), null);
            }
            log.info("[démo] livrables créés dans la Cohorte 2026-B.");
            return null;
        })));
    }

    private static Content text(String body) {
        return new Content(null, null, body.strip().replaceAll("\\s*\\n\\s*", " "), null);
    }

    private UUID activity(Cohort cohort, String title) {
        return activities.findAllByCohortIdAndDeletedAtIsNullOrderByPosition(cohort.getId()).stream()
                .filter(a -> a.getTitle().equals(title)).map(CohortActivity::getId).findFirst().orElse(null);
    }

    private Enrollment enrollment(Cohort cohort, String projectName) {
        Map<UUID, String> names = new java.util.HashMap<>();
        projects.findAll().forEach((Project p) -> names.put(p.getId(), p.getName()));
        return enrollments.findAllByCohortIdOrderByStartedAt(cohort.getId()).stream()
                .filter(e -> projectName.equals(names.get(e.getProjectId())) && e.isActive()).findFirst().orElse(null);
    }

    private CurrentMember as(UUID orgId, String email, MemberRole role) {
        Member m = users.findByEmail(email).flatMap(u -> members.findByUserId(u.getId())).orElseThrow();
        return new CurrentMember(m.getId(), orgId, m.getUserId(), role);
    }
}
