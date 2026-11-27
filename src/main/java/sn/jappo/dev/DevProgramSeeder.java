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
import sn.jappo.document.domain.DocumentTemplate;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Activity.DeliverableFormat;
import sn.jappo.program.domain.Activity.Kind;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ActivityRepository;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.program.domain.ProgramRepositories.StepRepository;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.tenant.TenantContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Programmes de démonstration de la Fabrique 360 (docs/produit.md, § 9.1), enchaînés
 * Pré-incubation → Incubation → Post-incubation / Accélération. Ibrahima Ndiaye est coach
 * éditeur des trois. Profil dev uniquement ; ne fait rien si la structure a déjà des programmes.
 */
@Component
@Profile("dev")
@Order(20)
public class DevProgramSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevProgramSeeder.class);

    private record A(String title, Kind kind, DeliverableFormat format, String template, Integer dueOffset) {
    }

    private record S(String title, List<A> activities) {
    }

    private record P(String title, String description, List<S> steps) {
    }

    private static A a(String title, Kind kind, DeliverableFormat format) {
        return new A(title, kind, format, null, null);
    }

    private static final List<P> PROGRAMS = List.of(
            new P("Pré-incubation", "Passer d'une idée à un projet validé : problème, clients, proposition de valeur, premier prototype.", List.of(
                    new S("Validation de l'idée", List.of(
                            a("Formuler le problème", Kind.TASK, DeliverableFormat.TEXT),
                            new A("Mener 10 entretiens clients", Kind.TASK, DeliverableFormat.FILE, null, 14),
                            a("Atelier idéation", Kind.WORKSHOP, null))),
                    new S("Proposition de valeur", List.of(
                            // J+48 : dans 3 jours pour la Cohorte 2026-B (commencée il y a 45 jours), visible sur l'accueil.
                            new A("Atelier proposition de valeur", Kind.WORKSHOP, null, null, 48),
                            new A("Business Model Canvas v1", Kind.TASK, DeliverableFormat.DOCUMENT, "BMC", 30))),
                    new S("Prototype MVP", List.of(
                            a("Définir le périmètre du MVP", Kind.TASK, DeliverableFormat.TEXT),
                            new A("Construire le prototype", Kind.TASK, DeliverableFormat.LINK, null, 60))),
                    new S("Pitch initial", List.of(
                            new A("Pitch deck v1", Kind.TASK, DeliverableFormat.DOCUMENT, "PITCH_DECK", 80),
                            a("Pitch devant le jury", Kind.SESSION, null))))),
            new P("Incubation", "Construire le produit, trouver ses premiers clients et structurer le modèle économique.", List.of(
                    new S("Développement produit", List.of(
                            a("Feuille de route produit", Kind.TASK, DeliverableFormat.FILE),
                            a("Tests utilisateurs", Kind.TASK, DeliverableFormat.FILE))),
                    new S("Marché et clients", List.of(
                            a("Étude de marché", Kind.TASK, DeliverableFormat.FILE),
                            a("Stratégie d'acquisition", Kind.TASK, DeliverableFormat.TEXT))),
                    new S("Business model avancé", List.of(
                            new A("Business plan", Kind.TASK, DeliverableFormat.DOCUMENT, "BUSINESS_PLAN", null),
                            new A("Business Model Canvas v2", Kind.TASK, DeliverableFormat.DOCUMENT, "BMC", null))),
                    new S("Mentorat stratégique", List.of(
                            // J+26 : dans 6 jours pour la Cohorte 2026 d'incubation (commencée il y a 20 jours).
                            new A("Séance de mentorat", Kind.SESSION, null, null, 26),
                            a("Plan d'action à 6 mois", Kind.TASK, DeliverableFormat.TEXT))))),
            new P("Post-incubation / Accélération", "Accélérer la croissance, structurer la gouvernance et lever des fonds.", List.of(
                    new S("Croissance", List.of(
                            a("Indicateurs de traction", Kind.TASK, DeliverableFormat.FILE),
                            a("Plan de croissance", Kind.TASK, DeliverableFormat.TEXT))),
                    new S("Gouvernance", List.of(
                            a("Statuts et pacte d'associés", Kind.TASK, DeliverableFormat.FILE),
                            a("Constitution d'un comité consultatif", Kind.WORKSHOP, null))),
                    new S("Financements", List.of(
                            new A("Pitch deck investisseurs", Kind.TASK, DeliverableFormat.DOCUMENT, "PITCH_DECK", null),
                            a("Plan de financement", Kind.TASK, DeliverableFormat.FILE))),
                    new S("Stratégie de partenariats et d'expansion", List.of(
                            a("Cartographie des partenaires", Kind.TASK, DeliverableFormat.TEXT),
                            a("Plan d'expansion", Kind.TASK, DeliverableFormat.FILE))))));

    private final OrganizationRepository organizations;
    private final UserAccountRepository users;
    private final MemberRepository members;
    private final ProgramRepository programs;
    private final StepRepository steps;
    private final ActivityRepository activities;
    private final DocumentTemplate.Repository templates;
    private final TransactionTemplate transaction;

    public DevProgramSeeder(OrganizationRepository organizations, UserAccountRepository users, MemberRepository members,
                            ProgramRepository programs, StepRepository steps, ActivityRepository activities,
                            DocumentTemplate.Repository templates, PlatformTransactionManager transactionManager) {
        this.organizations = organizations;
        this.users = users;
        this.members = members;
        this.programs = programs;
        this.steps = steps;
        this.activities = activities;
        this.templates = templates;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        organizations.findBySlug("fabrique-360").ifPresent(org -> TenantContext.callAs(org.getId(), () -> transaction.execute(s -> {
            if (!programs.findAllByDeletedAtIsNull().isEmpty()) return null;
            UUID editor = users.findByEmail("ibrahima.ndiaye@fabrique360.test")
                    .flatMap(u -> members.findByUserId(u.getId())).map(m -> m.getId()).orElse(null);
            List<Program> created = new ArrayList<>();
            for (P p : PROGRAMS) {
                Program program = new Program(p.title(), p.description());
                if (editor != null) program.replaceEditors(Set.of(editor), org.getId());
                program = programs.save(program);
                for (int i = 0; i < p.steps().size(); i++) {
                    S st = p.steps().get(i);
                    Step step = steps.save(new Step(program.getId(), st.title(), null, i));
                    for (int j = 0; j < st.activities().size(); j++) {
                        A ac = st.activities().get(j);
                        UUID template = ac.template() == null ? null
                                : templates.findByCode(ac.template()).map(t -> t.getId()).orElse(null);
                        activities.save(new Activity(step.getId(), new Activity.Content(ac.title(), null, ac.kind(), true,
                                ac.dueOffset(), ac.format(), template), j));
                    }
                }
                created.add(program);
            }
            // Chaîne : Pré-incubation → Incubation → Post-incubation / Accélération
            for (int i = 0; i + 1 < created.size(); i++) {
                Program current = created.get(i);
                current.update(current.getTitle(), current.getDescription(), created.get(i + 1).getId());
            }
            log.info("[démo] {} programmes créés pour la Fabrique 360.", created.size());
            return null;
        })));
    }
}
