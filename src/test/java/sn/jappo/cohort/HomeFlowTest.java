package sn.jappo.cohort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Accueil d'un admin ou d'un coach : à relire, retards, cohortes, séances à venir (docs/produit.md, § 7). */
class HomeFlowTest extends IntegrationTest {

    private Account admin;
    private Account coach;
    private String cohort;
    private String program;
    private String other;

    @BeforeEach
    void deuxProgrammes() throws Exception {
        admin = signupAdmin("Accueil");
        coach = invite(admin, "FACILITATOR");
        program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Atelier persona\",\"kind\":\"WORKSHOP\",\"dueOffsetDays\":12}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Point individuel\",\"kind\":\"SESSION\",\"dueOffsetDays\":40}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Problème\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\",\"dueOffsetDays\":5}", 201);
        // Cohorte commencée il y a 10 jours : l'atelier (J+12) tombe dans 2 jours, le point (J+40) dans 30.
        cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(10), today().plusDays(80), coach.memberId()), 201));

        // Un autre programme, sans ce coach
        other = id(post(admin, "/programs", "{\"title\":\"Incubation\"}", 201));
        post(admin, "/programs/" + other + "/steps", "{\"title\":\"Marché\"}", 201);
        post(admin, "/programs/" + other + "/cohorts", """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(today().plusDays(7), today().plusDays(90)), 201);
    }

    @Test
    void le_coach_voit_ce_qui_demande_une_action_dans_ses_cohortes() throws Exception {
        Account fatou = joinCohort(cohort, "AgriFresh");
        Account cheikh = joinCohort(cohort, "SunuPay");

        JsonNode home = get(coach, "/home", 200);
        assertThat(home.get("programs").size()).isEqualTo(1);
        assertThat(home.get("programs").get(0).get("title").asString()).isEqualTo("Pré-incubation");
        assertThat(home.get("cohorts").size()).isEqualTo(1);
        assertThat(home.get("activeProjects").asInt()).isEqualTo(2);
        // « Problème » (J+5) est en retard pour les deux projets
        assertThat(home.get("alerts").size()).isEqualTo(2);
        assertThat(home.get("alerts").get(0).get("type").asString()).isEqualTo("LATE");
        // Séances et ateliers des 14 prochains jours seulement
        JsonNode upcoming = home.get("upcoming");
        assertThat(upcoming.size()).isEqualTo(1);
        assertThat(upcoming.get(0).get("title").asString()).isEqualTo("Atelier persona");
        assertThat(upcoming.get(0).get("kind").asString()).isEqualTo("WORKSHOP");
        assertThat(upcoming.get(0).get("date").asString()).isEqualTo(today().plusDays(2).toString());
        assertThat(upcoming.get(0).get("programTitle").asString()).isEqualTo("Pré-incubation");

        // Un livrable rendu passe en tête : le coach peut agir tout de suite
        String enrollment = get(cheikh, "/my-journey", 200).get("items").get(0).get("enrollment").get("id").asString();
        String problem = activityId(cheikh, "Problème");
        post(cheikh, "/enrollments/" + enrollment + "/deliverables/" + problem + "/submissions", "{\"text\":\"Les commerçants\"}", 201);
        JsonNode alerts = get(coach, "/home", 200).get("alerts");
        assertThat(alerts.size()).isEqualTo(2);
        assertThat(alerts.get(0).get("type").asString()).isEqualTo("REVIEW");
        assertThat(alerts.get(0).get("projectName").asString()).isEqualTo("SunuPay");
        assertThat(alerts.get(0).get("enrollmentId").asString()).isEqualTo(enrollment);
        assertThat(alerts.get(1).get("projectName").asString()).isEqualTo("AgriFresh");
        assertThat(fatou).isNotNull();
    }

    @Test
    void l_admin_voit_tous_les_programmes_un_entrepreneur_n_y_a_pas_acces() throws Exception {
        JsonNode home = get(admin, "/home", 200);
        assertThat(home.get("programs").size()).isEqualTo(2);
        // En cours d'abord, puis à venir
        assertThat(home.get("cohorts").get(0).get("name").asString()).isEqualTo("Cohorte A");
        assertThat(home.get("cohorts").get(1).get("status").asString()).isEqualTo("UPCOMING");

        Account newcomer = invite(admin, "FACILITATOR");
        JsonNode empty = get(newcomer, "/home", 200);
        assertThat(empty.get("cohorts").size()).isZero();
        assertThat(empty.get("alerts").size()).isZero();
        assertThat(empty.get("upcoming").size()).isZero();

        Account fatou = joinCohort(cohort, "AgriFresh");
        get(fatou, "/home", 403);
    }

    private String activityId(Account account, String title) throws Exception {
        for (JsonNode step : get(account, "/my-journey", 200).get("items").get(0).get("steps")) {
            for (JsonNode a : step.get("activities")) {
                if (a.get("title").asString().equals(title)) return a.get("id").asString();
            }
        }
        throw new AssertionError("Activité introuvable : " + title);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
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

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode get(Account who, String path, int status) throws Exception {
        return read(perform(getRequest(org(who, path)), who.accessToken(), null, status));
    }

    private static JsonNode read(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        return body.isEmpty() ? null : JSON.readTree(body);
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }

    @Test
    void un_programme_archive_quitte_l_accueil_sauf_ses_cohortes_avec_des_projets_en_cours() throws Exception {
        joinCohort(cohort, "AgriFresh");
        post(admin, "/programs/" + other + "/archive", null, 200);
        post(admin, "/programs/" + program + "/archive", null, 200);

        // Cohorte B (à venir, vide) disparaît ; Cohorte A garde son projet en cours, donc ses alertes
        JsonNode home = get(admin, "/home", 200);
        assertThat(home.get("cohorts").size()).isEqualTo(1);
        assertThat(home.get("cohorts").get(0).get("name").asString()).isEqualTo("Cohorte A");
        assertThat(home.get("alerts").size()).isEqualTo(1);

        post(admin, "/programs/" + other + "/unarchive", null, 200);
        assertThat(get(admin, "/home", 200).get("cohorts").size()).isEqualTo(2);
    }
}
