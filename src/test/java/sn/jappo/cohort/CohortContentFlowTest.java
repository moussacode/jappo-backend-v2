package sn.jappo.cohort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Activités ajoutées dans une cohorte : pour tous les projets ou un seul (docs/produit.md, § 6.3). */
class CohortContentFlowTest extends IntegrationTest {

    private Account admin;
    private Account coach;
    private String program;
    private String cohort;
    private String step1;
    private String step2;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Activités de cohorte");
        coach = invite(admin, "FACILITATOR");
        program = id(post(admin, "/programs", "{\"title\":\"Incubation\"}", 201));
        String p1 = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        String p2 = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Marché\"}", 201));
        post(admin, "/steps/" + p1 + "/activities", "{\"title\":\"Atelier\",\"kind\":\"WORKSHOP\"}", 201);
        post(admin, "/steps/" + p2 + "/activities", "{\"title\":\"Étude\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\"}", 201);
        LocalDate start = today().minusDays(2);
        cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(start, start.plusDays(90), coach.memberId()), 201));
        JsonNode content = get(admin, "/cohorts/" + cohort + "/content", 200).get("items");
        step1 = content.get(0).get("id").asString();
        step2 = content.get(1).get("id").asString();
    }

    @Test
    void le_coach_ajoute_une_activite_pour_toute_la_cohorte() throws Exception {
        Account fatou = joinCohort(cohort, "AgriFresh");
        Account moussa = joinCohort(cohort, "SolarBox");

        JsonNode added = post(coach, "/cohort-steps/" + step1 + "/activities", """
                {"title":"Visite terrain","kind":"SESSION","required":false,"dueDateOverride":"%s","position":0}
                """.formatted(today().plusDays(5)), 201);
        assertThat(added.get("origin").asString()).isEqualTo("COHORT");
        assertThat(added.get("enrollmentId").isNull()).isTrue();
        assertThat(added.get("dueDate").asString()).isEqualTo(today().plusDays(5).toString());
        assertThat(titles(get(admin, "/cohorts/" + cohort + "/content", 200), 0)).containsExactly("Visite terrain", "Atelier");

        // Les deux projets la voient, avec son origine, et leurs porteurs sont prévenus
        for (Account who : List.of(fatou, moussa)) {
            JsonNode a = get(who, "/my-journey", 200).get("items").get(0).get("steps").get(0).get("activities").get(0);
            assertThat(a.get("title").asString()).isEqualTo("Visite terrain");
            assertThat(a.get("origin").asString()).isEqualTo("COHORT");
            JsonNode bell = get(who, "/notifications", 200).get("items");
            assertThat(bell.get(0).get("type").asString()).isEqualTo("activity.added");
            assertThat(bell.get(0).get("payload").get("link").get("path").asString()).isEqualTo("parcours");
        }

        // Modifier, puis déplacer vers l'étape suivante
        JsonNode updated = json(perform(putRequest(org(coach, "/cohort-activities/" + id(added))), coach.accessToken(), """
                {"title":"Visite chez un client","kind":"SESSION","required":true,"dueOffsetDays":10}
                """, 200));
        assertThat(updated.get("title").asString()).isEqualTo("Visite chez un client");
        assertThat(updated.get("dueDateOverride").isNull()).isTrue();
        JsonNode moved = post(coach, "/cohort-activities/" + id(added) + "/move", "{\"stepId\":\"" + step2 + "\",\"position\":1}", 200);
        assertThat(titles(moved, 0)).containsExactly("Atelier");
        assertThat(titles(moved, 1)).containsExactly("Étude", "Visite chez un client");

        // Le programme n'est pas touché
        JsonNode programContent = get(admin, "/programs/" + program + "/content", 200);
        assertThat(programContent.toString()).doesNotContain("Visite");

        // Sans historique, elle se supprime ; la place se referme, et l'annulation la remet
        perform(deleteRequest(org(coach, "/cohort-activities/" + id(added))), coach.accessToken(), null, 204);
        assertThat(titles(get(admin, "/cohorts/" + cohort + "/content", 200), 1)).containsExactly("Étude");
        post(coach, "/cohort-activities/" + id(added) + "/restore", null, 200);
        assertThat(titles(get(admin, "/cohorts/" + cohort + "/content", 200), 1)).containsExactly("Étude", "Visite chez un client");
    }

    @Test
    void une_activite_ponctuelle_ne_concerne_qu_un_projet() throws Exception {
        Account fatou = joinCohort(cohort, "AgriFresh");
        Account moussa = joinCohort(cohort, "SolarBox");
        String fatouEnrollment = enrollmentOf("AgriFresh");

        JsonNode added = post(coach, "/cohort-steps/" + step1 + "/activities", """
                {"title":"Revoir le prix","kind":"TASK","deliverableFormat":"TEXT","enrollmentId":"%s"}
                """.formatted(fatouEnrollment), 201);
        assertThat(added.get("origin").asString()).isEqualTo("ENROLLMENT");
        assertThat(added.get("enrollmentId").asString()).isEqualTo(fatouEnrollment);

        // Fatou la voit et en est prévenue ; Moussa ni ne la voit, ni n'en est prévenu, ni n'y accède
        assertThat(journeyTitles(fatou)).contains("Revoir le prix");
        assertThat(journeyTitles(moussa)).doesNotContain("Revoir le prix");
        assertThat(get(fatou, "/notifications", 200).get("items").get(0).get("payload").get("excerpt").asString())
                .isEqualTo("Pour AgriFresh seulement.");
        assertThat(types(get(moussa, "/notifications", 200))).doesNotContain("activity.added");
        assertThat(get(moussa, "/cohorts/" + cohort + "/content", 200).toString()).doesNotContain("Revoir le prix");
        String moussaEnrollment = enrollmentOf("SolarBox");
        perform(getRequest(org(moussa, "/enrollments/" + moussaEnrollment + "/deliverables/" + id(added))), moussa.accessToken(), null, 404);

        // Une participation d'une autre cohorte est refusée
        post(coach, "/cohort-steps/" + step1 + "/activities", """
                {"title":"X","kind":"TASK","enrollmentId":"%s"}
                """.formatted(UUID.randomUUID()), 422);
    }

    @Test
    void une_activite_commencee_ne_se_supprime_plus() throws Exception {
        Account fatou = joinCohort(cohort, "AgriFresh");
        String enrollment = enrollmentOf("AgriFresh");
        JsonNode task = post(coach, "/cohort-steps/" + step1 + "/activities",
                "{\"title\":\"Note de synthèse\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\"}", 201);
        JsonNode workshop = post(coach, "/cohort-steps/" + step1 + "/activities", "{\"title\":\"Rencontre\",\"kind\":\"WORKSHOP\"}", 201);

        // Livrable rendu, case cochée : la suppression est refusée
        post(fatou, "/enrollments/" + enrollment + "/deliverables/" + id(task) + "/submissions", "{\"text\":\"Voici\"}", 201);
        perform(putRequest(org(fatou, "/enrollments/" + enrollment + "/completions/" + id(workshop))), fatou.accessToken(), null, 200);
        for (JsonNode a : List.of(task, workshop)) {
            JsonNode error = json(perform(deleteRequest(org(coach, "/cohort-activities/" + id(a))), coach.accessToken(), null, 409));
            assertThat(error.toString()).contains("HAS_HISTORY");
        }

        // Elle peut devenir facultative
        perform(putRequest(org(coach, "/cohort-activities/" + id(workshop))), coach.accessToken(),
                "{\"title\":\"Rencontre\",\"kind\":\"WORKSHOP\",\"required\":false}", 200);
    }

    @Test
    void droits_et_limites() throws Exception {
        Account fatou = joinCohort(cohort, "AgriFresh");
        Account otherCoach = invite(admin, "FACILITATOR");
        String body = "{\"title\":\"Extra\",\"kind\":\"TASK\"}";

        // Entrepreneur : interdit ; coach d'une autre cohorte : la cohorte n'existe pas pour lui
        post(fatou, "/cohort-steps/" + step1 + "/activities", body, 403);
        post(otherCoach, "/cohort-steps/" + step1 + "/activities", body, 404);

        // Une activité copiée du programme ne se modifie, ne se déplace ni ne se supprime ici
        String atelier = get(admin, "/cohorts/" + cohort + "/content", 200).get("items").get(0).get("activities").get(0).get("id").asString();
        perform(putRequest(org(admin, "/cohort-activities/" + atelier)), admin.accessToken(), body, 409);
        perform(deleteRequest(org(admin, "/cohort-activities/" + atelier)), admin.accessToken(), null, 409);
        post(admin, "/cohort-activities/" + atelier + "/move", "{\"stepId\":\"" + step2 + "\",\"position\":0}", 409);

        // Un document modèle exige son modèle
        post(admin, "/cohort-steps/" + step1 + "/activities", "{\"title\":\"Doc\",\"kind\":\"TASK\",\"deliverableFormat\":\"DOCUMENT\"}", 422);
    }

    // ------------------------------------------------------------------ outils

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return json(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode get(Account who, String path, int status) throws Exception {
        return json(perform(getRequest(org(who, path)), who.accessToken(), null, status));
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private static List<String> titles(JsonNode content, int step) {
        List<String> titles = new ArrayList<>();
        content.get("items").get(step).get("activities").forEach(a -> titles.add(a.get("title").asString()));
        return titles;
    }

    private List<String> journeyTitles(Account who) throws Exception {
        List<String> titles = new ArrayList<>();
        for (JsonNode s : get(who, "/my-journey", 200).get("items").get(0).get("steps")) {
            s.get("activities").forEach(a -> titles.add(a.get("title").asString()));
        }
        return titles;
    }

    private static List<String> types(JsonNode bell) {
        List<String> types = new ArrayList<>();
        bell.get("items").forEach(n -> types.add(n.get("type").asString()));
        return types;
    }

    private String enrollmentOf(String projectName) throws Exception {
        for (JsonNode e : get(admin, "/cohorts/" + cohort + "/enrollments", 200).get("items")) {
            if (e.get("projectName").asString().equals(projectName)) return e.get("id").asString();
        }
        throw new AssertionError(projectName);
    }

    private Account joinCohort(String cohortId, String projectName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        MvcResult accepted = perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Awa\",\"lastName\":\"Sy\",\"password\":\"%s\"}".formatted(PASSWORD), 200);
        JsonNode body = json(accepted);
        return new Account(email, body.get("accessToken").asString(), null, admin.organizationId(),
                UUID.fromString(body.get("memberId").asString()));
    }
}
