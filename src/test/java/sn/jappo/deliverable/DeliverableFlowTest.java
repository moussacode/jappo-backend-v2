package sn.jappo.deliverable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Livrables : rendre, corriger, valider, versions, fichiers, fil (docs/produit.md, § 5.3, 5.4 et 6.7). */
class DeliverableFlowTest extends IntegrationTest {

    private static final String BMC = "0193f000-0000-7000-8000-000000000001";

    @org.springframework.beans.factory.annotation.Autowired
    private sn.jappo.file.app.FileJanitor janitor;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private Account admin;
    private Account coach;
    private Account fatou;
    private String cohort;
    private String enrollment;

    @BeforeEach
    void cohorte() throws Exception {
        admin = signupAdmin("Livrables");
        coach = invite(admin, "FACILITATOR");
        String program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Atelier\",\"kind\":\"WORKSHOP\"}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Problème\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\",\"dueOffsetDays\":5}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Pitch\",\"kind\":\"TASK\",\"required\":false,\"deliverableFormat\":\"FILE\"}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Site\",\"kind\":\"TASK\",\"required\":false,\"deliverableFormat\":\"LINK\"}", 201);
        post(admin, "/steps/" + step + "/activities", """
                {"title":"BMC","kind":"TASK","required":false,"deliverableFormat":"DOCUMENT","documentTemplateId":"%s"}""".formatted(BMC), 201);
        cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(10), today().plusDays(80), coach.memberId()), 201));
        fatou = joinCohort(cohort, "AgriFresh");
        enrollment = get(fatou, "/my-journey", 200).get("items").get(0).get("enrollment").get("id").asString();
    }

    @Test
    void rendre_corriger_puis_valider_un_texte() throws Exception {
        String problem = activity("Problème");
        String path = "/enrollments/" + enrollment + "/deliverables/" + problem;

        JsonNode initial = get(fatou, path, 200);
        assertThat(initial.get("status").asString()).isEqualTo("TO_SUBMIT");
        assertThat(initial.get("late").asBoolean()).isTrue(); // J+5, cohorte commencée il y a 10 jours
        assertThat(initial.get("rights").get("canSubmit").asBoolean()).isTrue();
        assertThat(initial.get("reviewers").get(0).get("memberId").asString()).isEqualTo(coach.memberId().toString());

        // Brouillon : visible du seul porteur ; un coach ne peut pas en écrire
        JsonNode draft = put(fatou, path + "/draft", "{\"text\":\"Les maraîchers perdent 30 %\"}", 200);
        assertThat(draft.get("draft").get("text").asString()).isEqualTo("Les maraîchers perdent 30 %");
        assertThat(get(coach, path, 200).get("draft").isNull()).isTrue();
        put(coach, path + "/draft", "{\"text\":\"x\"}", 403);

        // Rendre à partir du brouillon : version 1, « Rendu », plus de retard
        JsonNode submitted = post(fatou, path + "/submissions", "{}", 201);
        assertThat(submitted.get("status").asString()).isEqualTo("SUBMITTED");
        assertThat(submitted.get("versions").size()).isEqualTo(1);
        assertThat(submitted.get("draft").isNull()).isTrue();
        assertThat(submitted.get("late").asBoolean()).isFalse();
        post(fatou, path + "/submissions", "{\"text\":\"encore\"}", 409);

        // Le coach le voit à relire : file de la cohorte, compteurs, alerte du tableau de bord
        JsonNode reviews = get(coach, "/cohorts/" + cohort + "/reviews", 200).get("items");
        assertThat(reviews.size()).isEqualTo(1);
        assertThat(reviews.get(0).get("activityTitle").asString()).isEqualTo("Problème");
        assertThat(get(coach, "/cohorts/" + cohort + "/enrollments", 200).get("items").get(0).get("toReviewCount").asInt()).isEqualTo(1);
        assertThat(get(coach, "/cohorts/" + cohort, 200).get("toReviewCount").asInt()).isEqualTo(1);

        // Correction demandée : texte obligatoire, échéance de correction facultative
        post(coach, path + "/request-changes", "{\"body\":\" \"}", 422);
        post(coach, path + "/request-changes", "{\"body\":\"Chiffrez.\",\"correctionDueDate\":\"%s\"}".formatted(today().minusDays(1)), 422);
        JsonNode changes = post(coach, path + "/request-changes",
                "{\"body\":\"Chiffrez le problème.\",\"correctionDueDate\":\"%s\"}".formatted(today().plusDays(3)), 200);
        assertThat(changes.get("status").asString()).isEqualTo("CHANGES_REQUESTED");
        assertThat(changes.get("dueDate").asString()).isEqualTo(today().plusDays(3).toString());
        assertThat(changes.get("correctionDue").asBoolean()).isTrue();
        assertThat(changes.get("late").asBoolean()).isFalse();
        post(coach, path + "/approve", "{}", 409); // seul un livrable rendu se valide

        // L'accueil de l'entrepreneur : les derniers retours de l'équipe (pas les siens)
        JsonNode feedback = get(fatou, "/enrollments/" + enrollment + "/feedback", 200).get("items");
        assertThat(feedback.get(0).get("kind").asString()).isEqualTo("CHANGES_REQUESTED");
        assertThat(feedback.get(0).get("body").asString()).isEqualTo("Chiffrez le problème.");
        assertThat(feedback.get(0).get("author").get("memberId").asString()).isEqualTo(coach.memberId().toString());
        assertThat(feedback.get(0).get("activityTitle").isNull()).isFalse();
        get(joinCohort(cohort, "Curieux"), "/enrollments/" + enrollment + "/feedback", 404);

        // Version 2, puis validation : l'activité est terminée, la progression avance
        assertThat(post(fatou, path + "/submissions", "{\"text\":\"30 % de pertes, 1 200 maraîchers.\"}", 201)
                .get("versions").size()).isEqualTo(2);
        post(fatou, path + "/approve", "{}", 403);
        JsonNode approved = post(coach, path + "/approve", "{\"body\":\"Très clair.\"}", 200);
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("rights").get("canReopen").asBoolean()).isTrue();
        JsonNode journey = get(fatou, "/my-journey", 200).get("items").get(0);
        assertThat(journey.get("enrollment").get("progress").asInt()).isEqualTo(50); // 1 obligatoire sur 2
        JsonNode activity = findActivity(journey, "Problème");
        assertThat(activity.get("state").asString()).isEqualTo("DONE");
        assertThat(activity.get("deliverableStatus").asString()).isEqualTo("APPROVED");
        assertThat(activity.get("versionCount").asInt()).isEqualTo(2);

        // Les versions restent consultables ; le fil garde les décisions
        assertThat(get(coach, path + "/versions/1", 200).get("text").asString()).isEqualTo("Les maraîchers perdent 30 %");
        JsonNode thread = get(fatou, path + "/comments", 200).get("items");
        assertThat(thread.size()).isEqualTo(2);
        assertThat(thread.get(0).get("kind").asString()).isEqualTo("CHANGES_REQUESTED");
        assertThat(thread.get(0).get("versionNumber").asInt()).isEqualTo(1);
        assertThat(thread.get(1).get("kind").asString()).isEqualTo("APPROVED");

        // Rouvrir : commentaire obligatoire, retour à « À corriger »
        post(coach, path + "/reopen", "{}", 422);
        assertThat(post(coach, path + "/reopen", "{\"body\":\"Ajoutez la source.\"}", 200).get("status").asString())
                .isEqualTo("CHANGES_REQUESTED");
    }

    @Test
    void seuls_les_porteurs_les_coachs_de_la_cohorte_et_l_admin_y_ont_acces() throws Exception {
        String path = "/enrollments/" + enrollment + "/deliverables/" + activity("Problème");
        Account other = joinCohort(cohort, "SunuPay");
        Account otherCoach = invite(admin, "FACILITATOR");
        get(other, path, 404);
        get(otherCoach, path, 404);
        get(otherCoach, "/cohorts/" + cohort + "/reviews", 404);
        get(admin, path, 200);
        // Une activité sans livrable n'a pas de livrable
        get(fatou, "/enrollments/" + enrollment + "/deliverables/" + activity("Atelier"), 404);
    }

    @Test
    void un_nouvel_essai_avec_la_meme_cle_ne_cree_pas_de_seconde_version() throws Exception {
        String path = "/enrollments/" + enrollment + "/deliverables/" + activity("Problème");
        String key = UUID.randomUUID().toString();
        var first = postRequest(org(fatou, path + "/submissions")).header("Idempotency-Key", key);
        assertThat(read(perform(first, fatou.accessToken(), "{\"text\":\"Version 1\"}", 201)).get("versions").size()).isEqualTo(1);

        // La réponse s'est perdue, l'écran renvoie la même demande : pas de 409, pas de version 2
        var again = postRequest(org(fatou, path + "/submissions")).header("Idempotency-Key", key);
        JsonNode replay = read(perform(again, fatou.accessToken(), "{\"text\":\"Version 1\"}", 201));
        assertThat(replay.get("versions").size()).isEqualTo(1);
        assertThat(replay.get("status").asString()).isEqualTo("SUBMITTED");

        // Une autre clé, c'est un autre rendu : refusé tant que le coach n'a pas répondu
        var other = postRequest(org(fatou, path + "/submissions")).header("Idempotency-Key", UUID.randomUUID().toString());
        perform(other, fatou.accessToken(), "{\"text\":\"Version 2\"}", 409);
        var tooLong = postRequest(org(fatou, path + "/submissions")).header("Idempotency-Key", "x".repeat(65));
        perform(tooLong, fatou.accessToken(), "{\"text\":\"Version 2\"}", 422);
    }

    @Test
    void les_fichiers_jamais_joints_sont_supprimes_au_bout_d_une_semaine() throws Exception {
        byte[] pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        String pitch = "/enrollments/" + enrollment + "/deliverables/" + activity("Pitch");
        String kept = upload(fatou, "pitch.pdf", pdf, 201).get("id").asString();
        String abandoned = upload(fatou, "brouillon.pdf", pdf, 201).get("id").asString();
        post(fatou, pitch + "/submissions",
                "{\"fileId\":\"%s\"}".formatted(kept), 201);

        // Le lendemain, rien ne bouge : on laisse le temps de finir ce qui est commencé
        clock.advance(Duration.ofDays(1));
        janitor.purgeAbandoned();
        assertThat(fileExists(abandoned)).isTrue();

        clock.advance(Duration.ofDays(7));
        assertThat(janitor.purgeAbandoned()).isPositive();
        assertThat(fileExists(abandoned)).isFalse();
        assertThat(fileExists(kept)).isTrue();
        coach = reconnect(coach);
        perform(getRequest(org(coach, pitch + "/versions/1/file")),
                coach.accessToken(), null, 200);
    }

    @Test
    void le_menage_connait_toutes_les_tables_qui_pointent_vers_un_fichier() {
        var declared = sn.jappo.file.app.FileJanitor.REFERENCES.stream().map(r -> r[0] + "." + r[1]).sorted().toList();
        var actual = jdbc.queryForList("""
                SELECT DISTINCT CONCAT(TABLE_NAME, '.', COLUMN_NAME) FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'stored_file' AND REFERENCED_COLUMN_NAME = 'id'
                ORDER BY 1""", String.class);
        assertThat(declared).isEqualTo(actual);
    }

    @Test
    void fichier_lien_et_document() throws Exception {
        // Fichier : type lu sur le contenu, liste blanche ; seul l'auteur du téléversement peut le joindre
        byte[] pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        JsonNode file = upload(fatou, "pitch.pdf", pdf, 201);
        assertThat(file.get("contentType").asString()).isEqualTo("application/pdf");
        upload(fatou, "photo.pdf", new byte[]{'M', 'Z', 0, 0, 1, 2, 3, 4}, 415);
        String coachFile = upload(coach, "note.pdf", pdf, 201).get("id").asString();

        String pitch = "/enrollments/" + enrollment + "/deliverables/" + activity("Pitch");
        post(fatou, pitch + "/submissions", "{}", 422);
        post(fatou, pitch + "/submissions", "{\"fileId\":\"%s\"}".formatted(coachFile), 422);
        JsonNode sent = post(fatou, pitch + "/submissions", "{\"fileId\":\"%s\"}".formatted(file.get("id").asString()), 201);
        assertThat(sent.get("versions").get(0).get("file").get("name").asString()).isEqualTo("pitch.pdf");
        put(fatou, pitch + "/draft", "{\"text\":\"x\"}", 409); // un fichier se rend sans brouillon

        MvcResult download = perform(getRequest(org(coach, pitch + "/versions/1/file")), coach.accessToken(), null, 200);
        assertThat(download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).startsWith("attachment").contains("pitch.pdf");
        assertThat(download.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(download.getResponse().getContentAsByteArray()).isEqualTo(pdf);

        // Lien : seulement http(s)
        String site = "/enrollments/" + enrollment + "/deliverables/" + activity("Site");
        post(fatou, site + "/submissions", "{\"url\":\"javascript:alert(1)\"}", 422);
        post(fatou, site + "/submissions", "{\"url\":\"agrifresh.sn\"}", 422);
        assertThat(post(fatou, site + "/submissions", "{\"url\":\"https://agrifresh.sn\"}", 201)
                .get("versions").get(0).get("url").asString()).isEqualTo("https://agrifresh.sn");

        // Document modèle : seulement ses blocs ; rendu à partir du brouillon
        String bmc = "/enrollments/" + enrollment + "/deliverables/" + activity("BMC");
        assertThat(get(fatou, bmc, 200).get("activity").get("documentTemplateName").asString()).isEqualTo("Business Model Canvas");
        put(fatou, bmc + "/draft", "{\"document\":{\"inconnu\":\"x\"}}", 422);
        post(fatou, bmc + "/submissions", "{}", 422); // rien à rendre
        put(fatou, bmc + "/draft", "{\"document\":{\"value\":\"Des légumes frais livrés en 24 h\",\"segments\":\"  \"}}", 200);
        post(fatou, bmc + "/submissions", "{}", 201);
        JsonNode version = get(coach, bmc + "/versions/1", 200);
        assertThat(version.get("document").get("value").asString()).isEqualTo("Des légumes frais livrés en 24 h");
        assertThat(version.get("document").has("segments")).isFalse();
    }

    @Test
    void fil_de_commentaires() throws Exception {
        String path = "/enrollments/" + enrollment + "/deliverables/" + activity("Problème");
        post(fatou, path + "/comments", "{\"body\":\"\"}", 422);
        JsonNode mine = post(fatou, path + "/comments", "{\"body\":\"Une question sur la consigne\"}", 201);
        assertThat(mine.get("editableUntil").isNull()).isFalse();
        String commentPath = path + "/comments/" + id(mine);

        // L'auteur modifie son message ; personne d'autre
        assertThat(patch(fatou, commentPath, "{\"body\":\"Une question sur l'échéance\"}", 200).get("editedAt").isNull()).isFalse();
        patch(coach, commentPath, "{\"body\":\"non\"}", 403);
        post(coach, path + "/comments", "{\"body\":\"Bien sûr, demandez.\"}", 201);

        // Passé 15 minutes, il ne se modifie plus
        clock.advance(Duration.ofMinutes(16));
        fatou = reconnect(fatou); // le jeton d'accès dure 15 minutes
        coach = reconnect(coach);
        patch(fatou, commentPath, "{\"body\":\"trop tard\"}", 403);
        JsonNode thread = get(coach, path + "/comments", 200).get("items");
        assertThat(thread.size()).isEqualTo(2);
        assertThat(thread.get(0).get("body").asString()).isEqualTo("Une question sur l'échéance");

        // Supprimer dans les 15 minutes : il reste « message supprimé »
        JsonNode another = post(fatou, path + "/comments", "{\"body\":\"Oups\"}", 201);
        perform(deleteRequest(org(fatou, path + "/comments/" + id(another))), fatou.accessToken(), null, 204);
        JsonNode last = get(fatou, path + "/comments", 200).get("items").get(2);
        assertThat(last.get("deleted").asBoolean()).isTrue();
        assertThat(last.get("body").isNull()).isTrue();
    }

    // ------------------------------------------------------------------ outils

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private String activity(String title) throws Exception {
        return findActivity(get(fatou, "/my-journey", 200).get("items").get(0), title).get("id").asString();
    }

    private static JsonNode findActivity(JsonNode journey, String title) {
        for (JsonNode step : journey.get("steps")) for (JsonNode a : step.get("activities")) {
            if (a.get("title").asString().equals(title)) return a;
        }
        throw new AssertionError(title);
    }

    private Account joinCohort(String cohortId, String projectName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode body = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(PASSWORD), 200));
        return new Account(email, body.get("accessToken").asString(), null, admin.organizationId(), UUID.fromString(body.get("memberId").asString()));
    }

    private Account reconnect(Account who) throws Exception {
        Account fresh = login(who.email(), PASSWORD);
        return new Account(who.email(), fresh.accessToken(), null, who.organizationId(), who.memberId());
    }

    private JsonNode upload(Account who, String name, byte[] content, int status) throws Exception {
        var request = multipart(org(who, "/files")).file(new MockMultipartFile("file", name, "application/pdf", content))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(status);
        return status < 300 ? json(result) : null;
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode put(Account who, String path, String body, int status) throws Exception {
        return read(perform(putRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode patch(Account who, String path, String body, int status) throws Exception {
        return read(perform(patchRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode get(Account who, String path, int status) throws Exception {
        return read(perform(getRequest(org(who, path)), who.accessToken(), null, status));
    }

    private static JsonNode read(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        return body.isEmpty() ? null : JSON.readTree(body);
    }

    private boolean fileExists(String id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM stored_file WHERE id = UUID_TO_BIN(?)", Integer.class, id) == 1;
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }
}
