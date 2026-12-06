package sn.jappo.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.chat.app.ChatService;
import sn.jappo.chat.domain.Channel;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.deliverable.app.DeliverableService;
import sn.jappo.deliverable.app.DeliverableService.Content;
import sn.jappo.file.app.FileService;
import sn.jappo.meeting.app.MeetingService;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.tenant.TenantContext;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Structure vitrine, pour la page d'accueil publique et les démonstrations : la Fabrique 360 telle
 * qu'elle vit au quotidien (livrables rendus et relus, quelques retours en attente, un seul retard,
 * des séances cette semaine, des canaux qui échangent, deux projets en incubation).
 * <p>
 * Ne tourne que si {@code app.demo.showcase=true} (variable APP_DEMO_SHOWCASE), sur une base neuve
 * (jappo_vitrine) : jamais sur une base qui a déjà ses propres données. Après les autres seeders.
 */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "app.demo.showcase", havingValue = "true")
@Order(100)
public class DevShowcaseSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevShowcaseSeeder.class);
    private static final String DOMAIN = "@fabrique360.test";

    private final OrganizationRepository organizations;
    private final UserAccountRepository users;
    private final MemberRepository members;
    private final CohortRepository cohortRepository;
    private final CohortActivityRepository activities;
    private final EnrollmentRepository enrollments;
    private final ProjectRepository projects;
    private final CohortService cohorts;
    private final DeliverableService deliverables;
    private final FileService files;
    private final MeetingService meetings;
    private final ChatService chat;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public DevShowcaseSeeder(OrganizationRepository organizations, UserAccountRepository users, MemberRepository members,
                             CohortRepository cohortRepository, CohortActivityRepository activities,
                             EnrollmentRepository enrollments, ProjectRepository projects, CohortService cohorts,
                             DeliverableService deliverables, FileService files, MeetingService meetings, ChatService chat,
                             PasswordEncoder encoder, JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                             Clock clock) {
        this.organizations = organizations;
        this.users = users;
        this.members = members;
        this.cohortRepository = cohortRepository;
        this.activities = activities;
        this.enrollments = enrollments;
        this.projects = projects;
        this.cohorts = cohorts;
        this.deliverables = deliverables;
        this.files = files;
        this.meetings = meetings;
        this.chat = chat;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.existsByEmail("khady.sow" + DOMAIN)) return;
        organizations.findBySlug("fabrique-360").ifPresent(org -> TenantContext.callAs(org.getId(), () -> {
            Map<String, UUID> syntheses = transaction.execute(s -> interviewFiles(org.getId()));
            syntheses.forEach((project, fileId) -> jdbc.update(
                    "update stored_file set created_by = UUID_TO_BIN(?) where id = UUID_TO_BIN(?)",
                    as(org.getId(), PROJECTS.get(project).login(), MemberRole.PARTICIPANT).userId().toString(), fileId.toString()));
            transaction.executeWithoutResult(s -> {
                incubation(org.getId());
                deliverables(org.getId(), syntheses);
                meetings(org.getId());
                conversations(org.getId());
            });
            return null;
        }));
        log.info("[vitrine] Fabrique 360 enrichie : livrables, séances, messages, projets en incubation.");
    }

    private record P(String login, String project, String interviewsSummary) {
    }

    private static final Map<String, P> PROJECTS = Map.of(
            "AgriFresh", new P("fatou.ndiaye", "AgriFresh", "12 restaurants et 9 maraîchers de Thiès interrogés."),
            "SunuPay", new P("cheikh.diop", "SunuPay", "14 commerçants du marché Sandaga interrogés."),
            "Teranga Santé", new P("ndeye.sarr", "Teranga Santé", "12 femmes et 3 sages-femmes de Kaolack interrogées."),
            "EcoBriques", new P("moussa.ba", "EcoBriques", "10 autoconstructeurs et 4 quincailliers de Pikine interrogés."),
            "Kër Couture", new P("aminata.kane", "Kër Couture", null));

    /**
     * Synthèses d'entretiens en PDF. Un fichier ne peut être joint que par la personne qui l'a envoyé :
     * sans personne connectée, l'auteur est renseigné à la main.
     */
    private Map<String, UUID> interviewFiles(UUID orgId) {
        Map<String, UUID> ids = new HashMap<>();
        PROJECTS.values().stream().filter(p -> p.interviewsSummary() != null).forEach(p -> {
            CurrentMember owner = as(orgId, p.login(), MemberRole.PARTICIPANT);
            UUID file = files.upload(owner, pdf("Synthese-entretiens-" + p.project().replace(' ', '-') + ".pdf",
                    "Synthese des entretiens clients - " + p.project(), p.interviewsSummary())).getId();
            ids.put(p.project(), file);
        });
        return ids;
    }

    /** Deux projets dans la Cohorte 2026 (Incubation), qui était vide. */
    private void incubation(UUID orgId) {
        Cohort incubation = cohort("Cohorte 2026");
        Map<String, String[]> people = Map.of(
                "khady.sow", new String[]{"Khady", "Sow", "Sama Tontine", "Une tontine numérique pour les groupements de femmes."},
                "lamine.faye", new String[]{"Lamine", "Faye", "Dëkk Énergie", "Des kits solaires payables par mobile pour les villages."});
        String hash = encoder.encode(DevDataSeeder.DEMO_PASSWORD);
        people.forEach((login, p) -> {
            UserAccount account = new UserAccount(login + DOMAIN, p[0], p[1]);
            account.setPasswordHash(hash);
            account.markEmailVerified(clock.instant());
            account = users.save(account);
            Member member = members.save(new Member(account.getId(), MemberRole.PARTICIPANT, clock.instant()));
            cohorts.enroll(member.getId(), incubation.getId(), p[2], p[3]);
        });
    }

    /**
     * Pré-incubation, Cohorte 2026-B (jour 45 sur 105). Les seeders de base ont déjà rendu quelques textes ;
     * ici, les entretiens et les Business Model Canvas. Un seul retard réel : les entretiens de Kër Couture.
     */
    private void deliverables(UUID orgId, Map<String, UUID> syntheses) {
        Cohort cohort = cohort("Cohorte 2026-B");
        UUID problem = activity(cohort, "Formuler le problème");
        UUID interviews = activity(cohort, "Mener 10 entretiens clients");
        UUID bmc = activity(cohort, "Business Model Canvas v1");
        UUID ideation = activity(cohort, "Atelier idéation");
        CurrentMember ibrahima = as(orgId, "ibrahima.ndiaye", MemberRole.FACILITATOR);
        CurrentMember mariama = as(orgId, "mariama.ba", MemberRole.FACILITATOR);

        Map<String, P> list = PROJECTS;
        list.values().forEach(p -> {
            Enrollment e = enrollment(cohort, p.project());
            CurrentMember owner = as(orgId, p.login(), MemberRole.PARTICIPANT);
            if (ideation != null && e.completion(ideation).isEmpty()) {
                e.complete(ideation, ibrahima.memberId(), clock.instant().minus(Duration.ofDays(38)), orgId);
            }
            if (syntheses.containsKey(p.project())) {
                UUID file = syntheses.get(p.project());
                deliverables.submit(owner, e.getId(), interviews, new Content(file, null, null, null), null);
                if (!p.project().equals("SunuPay")) {
                    deliverables.approve(ibrahima, e.getId(), interviews, "Belle matière, les verbatims sont parlants. Validé.");
                }
            }
        });

        // Problème : Kër Couture et EcoBriques validés (AgriFresh attend son retour, SunuPay corrige).
        Enrollment ker = enrollment(cohort, "Kër Couture");
        CurrentMember aminata = as(orgId, "aminata.kane", MemberRole.PARTICIPANT);
        deliverables.submit(aminata, ker.getId(), problem, text("Les tailleurs de Dakar perdent des clientes faute de "
                + "délais fiables : 4 commandes sur 10 sont livrées en retard pendant les fêtes."), null);
        deliverables.approve(mariama, ker.getId(), problem, "Très clair. Les fêtes sont un bon angle.");
        Enrollment eco = enrollment(cohort, "EcoBriques");
        CurrentMember moussa = as(orgId, "moussa.ba", MemberRole.PARTICIPANT);
        deliverables.submit(moussa, eco.getId(), problem, text("Construire coûte cher en banlieue : le parpaing "
                + "représente 40 % du budget gros œuvre, et le plastique s'accumule dans les quartiers."), null);
        deliverables.approve(ibrahima, eco.getId(), problem, "Deux problèmes, une solution : bien posé.");
        deliverables.approve(ibrahima, eco.getId(), bmc, "Canvas solide. Pensez aux coûts de collecte du plastique.");

        // Business Model Canvas : Teranga validé, AgriFresh à corriger, SunuPay et Kër Couture à relire.
        Map<String, Map<String, String>> canvases = Map.of(
                "Teranga Santé", canvas("Rappels SMS et vocaux en wolof pour les consultations prénatales.",
                        "Femmes enceintes en zone rurale ; postes de santé.", "Agents de santé communautaires, radio locale.",
                        "Abonnement payé par les districts sanitaires et les ONG.", "Ministère de la Santé, opérateurs télécoms."),
                "AgriFresh", canvas("Des légumes frais de Thiès livrés chaque matin aux restaurants de Dakar.",
                        "Restaurants et cantines de Dakar ; maraîchers de Thiès.", "Commandes par WhatsApp, tournée de livraison.",
                        "Commission de 12 % sur chaque commande.", "Coopératives maraîchères, transporteurs."),
                "SunuPay", canvas("Encaisser par mobile sans terminal, avec un simple QR code.",
                        "Commerçants des marchés de Dakar.", "Agents terrain, associations de commerçants.",
                        "1 % par transaction, plafonné.", "Opérateurs de mobile money."),
                "Kër Couture", canvas("Un suivi de commande par SMS pour les ateliers de couture.",
                        "Ateliers de couture et leurs clientes.", "Démarchage des ateliers, bouche-à-oreille.",
                        "Abonnement mensuel par atelier.", "Fournisseurs de tissus, influenceuses mode."));
        canvases.forEach((name, fields) -> {
            Enrollment e = enrollment(cohort, name);
            CurrentMember owner = as(orgId, list.get(name).login(), MemberRole.PARTICIPANT);
            deliverables.submit(owner, e.getId(), bmc, new Content(null, null, null, fields), null);
        });
        deliverables.approve(mariama, enrollment(cohort, "Teranga Santé").getId(), bmc, "Modèle de revenus réaliste. Validé.");
        deliverables.requestChanges(ibrahima, enrollment(cohort, "AgriFresh").getId(), bmc,
                "Très bon sur les segments. Précise la commission : 12 % couvre-t-il la livraison ? Ajoute tes coûts de transport.",
                LocalDate.now(clock).plusDays(5));
    }

    /** Trois séances cette semaine. */
    private void meetings(UUID orgId) {
        Cohort cohort = cohort("Cohorte 2026-B");
        CurrentMember ibrahima = as(orgId, "ibrahima.ndiaye", MemberRole.FACILITATOR);
        CurrentMember mariama = as(orgId, "mariama.ba", MemberRole.FACILITATOR);
        LocalDate today = LocalDate.now(clock);
        meetings.create(ibrahima, new MeetingService.Plan("Atelier proposition de valeur",
                        "Chaque projet présente sa proposition de valeur en 3 minutes, puis on la confronte aux entretiens.",
                        at(today.plusDays(3), 10, 0), 90, Meeting.Mode.ONLINE, null, Meeting.Audience.COHORT),
                new MeetingService.Link(cohort.getId(), null, activity(cohort, "Atelier proposition de valeur")), Set.of());
        meetings.create(ibrahima, new MeetingService.Plan("Point mentorat AgriFresh",
                        "Revoir le modèle de revenus et le coût de la tournée de livraison.",
                        at(today.plusDays(1), 15, 0), 45, Meeting.Mode.ONLINE, null, Meeting.Audience.PROJECT),
                new MeetingService.Link(null, enrollment(cohort, "AgriFresh").getId(), null), Set.of());
        meetings.create(mariama, new MeetingService.Plan("Préparer son pitch",
                        "Structure d'un pitch de 5 minutes, exemples, et questions fréquentes du jury.",
                        at(today.plusDays(5), 16, 30), 60, Meeting.Mode.IN_PERSON, "Fabrique 360, salle Baobab",
                        Meeting.Audience.COHORT),
                new MeetingService.Link(cohort.getId(), null, null), Set.of());
    }

    /** Le canal de la cohorte et celui d'AgriFresh, avec des échanges étalés sur quelques jours. */
    private void conversations(UUID orgId) {
        CurrentMember ibrahima = as(orgId, "ibrahima.ndiaye", MemberRole.FACILITATOR);
        CurrentMember mariama = as(orgId, "mariama.ba", MemberRole.FACILITATOR);
        CurrentMember fatou = as(orgId, "fatou.ndiaye", MemberRole.PARTICIPANT);
        CurrentMember cheikh = as(orgId, "cheikh.diop", MemberRole.PARTICIPANT);
        CurrentMember ndeye = as(orgId, "ndeye.sarr", MemberRole.PARTICIPANT);
        CurrentMember moussa = as(orgId, "moussa.ba", MemberRole.PARTICIPANT);

        UUID cohortChannel = channel(ibrahima, Channel.Kind.COHORT, "Cohorte 2026-B");
        UUID agriChannel = channel(fatou, Channel.Kind.PROJECT, "AgriFresh");
        Instant now = clock.instant();
        post(cohortChannel, ibrahima, now.minus(Duration.ofHours(50)),
                "Bonjour à tous ! L'atelier proposition de valeur a lieu jeudi à 10 h. Apportez la synthèse de vos entretiens 🙌");
        post(cohortChannel, fatou, now.minus(Duration.ofHours(49)), "Merci Ibrahima ! On aura aussi les retours des restaurants de Thiès.");
        post(cohortChannel, cheikh, now.minus(Duration.ofHours(26)), "Quelqu'un a un bon guide d'entretien à partager ?");
        post(cohortChannel, mariama, now.minus(Duration.ofHours(25)),
                "Oui : « Guide d'entretien client » dans les ressources de l'étape 1. Commencez par les questions sur le passé, pas sur votre idée.");
        post(cohortChannel, moussa, now.minus(Duration.ofHours(24)), "Top, merci Mariama !");
        post(cohortChannel, ndeye, now.minus(Duration.ofHours(3)), "Nos 12 entretiens de Kaolack sont rendus ✅ Merci pour les retours rapides.");
        post(agriChannel, ibrahima, now.minus(Duration.ofHours(5)),
                "Fatou, j'ai relu ton Business Model Canvas : très bon sur les segments. Regarde ma remarque sur la commission.");
        post(agriChannel, fatou, now.minus(Duration.ofHours(4)), "Merci ! Je refais le calcul avec le coût de la tournée et je te renvoie ça demain.");
        post(agriChannel, ibrahima, now.minus(Duration.ofMinutes(230)), "Parfait. On en parle au point de demain, 15 h.");
    }

    // ---------------------------------------------------------------------------------------------

    private void post(UUID channelId, CurrentMember author, Instant at, String body) {
        UUID id = chat.post(author, channelId, body, null, null).message().getId();
        Timestamp ts = Timestamp.from(at);
        jdbc.update("update message set created_at = ?, updated_at = ? where id = UUID_TO_BIN(?)", ts, ts, id.toString());
        jdbc.update("update channel set last_message_at = (select max(created_at) from message where channel_id = UUID_TO_BIN(?)) "
                + "where id = UUID_TO_BIN(?)", channelId.toString(), channelId.toString());
    }

    private UUID channel(CurrentMember viewer, Channel.Kind kind, String title) {
        return chat.list(viewer).stream()
                .filter(v -> v.channel().getKind() == kind && v.title().equals(title))
                .map(v -> v.channel().getId()).findFirst().orElseThrow();
    }

    private static Instant at(LocalDate day, int hour, int minute) {
        return day.atTime(LocalTime.of(hour, minute)).toInstant(ZoneOffset.UTC);
    }

    private static Content text(String body) {
        return new Content(null, null, body, null);
    }

    private static Map<String, String> canvas(String value, String segments, String channels, String revenues, String partners) {
        return Map.of("value", value, "segments", segments, "channels", channels, "revenues", revenues, "partners", partners);
    }

    private Cohort cohort(String name) {
        return cohortRepository.findAllByOrderByStartDateDesc().stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow();
    }

    private UUID activity(Cohort cohort, String title) {
        return activities.findAllByCohortIdAndDeletedAtIsNullOrderByPosition(cohort.getId()).stream()
                .filter(a -> a.getTitle().equals(title)).map(CohortActivity::getId).findFirst().orElse(null);
    }

    private Enrollment enrollment(Cohort cohort, String projectName) {
        Map<UUID, String> names = new HashMap<>();
        projects.findAll().forEach((Project p) -> names.put(p.getId(), p.getName()));
        return enrollments.findAllByCohortIdOrderByStartedAt(cohort.getId()).stream()
                .filter(e -> projectName.equals(names.get(e.getProjectId())) && e.isActive()).findFirst().orElseThrow();
    }

    private CurrentMember as(UUID orgId, String login, MemberRole role) {
        Member m = users.findByEmail(login + DOMAIN).flatMap(u -> members.findByUserId(u.getId())).orElseThrow();
        return new CurrentMember(m.getId(), orgId, m.getUserId(), role);
    }

    /** Un PDF d'une page, juste ce qu'il faut pour un aperçu lisible. */
    private static MultipartFile pdf(String name, String title, String line) {
        String stream = "BT /F1 20 Tf 60 760 Td (" + pdfText(title) + ") Tj /F1 12 Tf 0 -36 Td (" + pdfText(line) + ") Tj ET";
        String[] objects = {
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
                "<< /Length " + stream.getBytes(StandardCharsets.ISO_8859_1).length + " >>\nstream\n" + stream + "\nendstream"};
        StringBuilder out = new StringBuilder("%PDF-1.4\n");
        int[] offsets = new int[objects.length];
        for (int i = 0; i < objects.length; i++) {
            offsets[i] = out.toString().getBytes(StandardCharsets.ISO_8859_1).length;
            out.append(i + 1).append(" 0 obj\n").append(objects[i]).append("\nendobj\n");
        }
        int xref = out.toString().getBytes(StandardCharsets.ISO_8859_1).length;
        out.append("xref\n0 ").append(objects.length + 1).append("\n0000000000 65535 f \n");
        for (int offset : offsets) out.append(String.format("%010d 00000 n \n", offset));
        out.append("trailer\n<< /Size ").append(objects.length + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return new BytesFile(name, "application/pdf", out.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String pdfText(String text) {
        return text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
    }

    /** Fichier en mémoire, pour passer par le même chemin qu'un envoi depuis l'écran. */
    private record BytesFile(String name, String type, byte[] bytes) implements MultipartFile {
        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return name; }
        @Override public String getContentType() { return type; }
        @Override public boolean isEmpty() { return bytes.length == 0; }
        @Override public long getSize() { return bytes.length; }
        @Override public byte[] getBytes() { return bytes; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
        @Override public void transferTo(File dest) throws java.io.IOException { Files.write(dest.toPath(), bytes); }
    }
}
