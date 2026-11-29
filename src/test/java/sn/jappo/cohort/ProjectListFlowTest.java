package sn.jappo.cohort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Écran Projets : périmètre, filtres, tri, pagination, export CSV (docs/produit.md, § 7.2). */
class ProjectListFlowTest extends IntegrationTest {

    private Account admin;
    private Account coach;
    private String cohortA;
    private String programA;

    @BeforeEach
    void deuxCohortes() throws Exception {
        admin = signupAdmin("Projets");
        coach = invite(admin, "FACILITATOR");
        programA = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + programA + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Problème\",\"kind\":\"TASK\",\"dueOffsetDays\":5}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Persona\",\"kind\":\"TASK\",\"dueOffsetDays\":60}", 201);
        cohortA = id(post(admin, "/programs/" + programA + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(10), today().plusDays(80), coach.memberId()), 201));

        String programB = id(post(admin, "/programs", "{\"title\":\"Incubation\"}", 201));
        post(admin, "/programs/" + programB + "/steps", "{\"title\":\"Marché\"}", 201);
        String cohortB = id(post(admin, "/programs/" + programB + "/cohorts", """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(today().minusDays(3), today().plusDays(90)), 201));

        joinCohort(cohortA, "AgriFresh", "Fatou", "Ndiaye");
        joinCohort(cohortA, "SunuPay", "Cheikh", "Sène");
        joinCohort(cohortB, "=Kaay", "Awa", "Fall");
    }

    @Test
    void le_coach_ne_voit_que_les_projets_de_ses_cohortes_et_filtre() throws Exception {
        JsonNode all = get(admin, "/projects", 200);
        assertThat(all.get("page").get("totalElements").asInt()).isEqualTo(3);
        assertThat(all.get("counts").get("all").asInt()).isEqualTo(3);

        JsonNode mine = get(coach, "/projects", 200);
        assertThat(names(mine)).containsExactly("AgriFresh", "SunuPay");
        JsonNode first = mine.get("items").get(0);
        assertThat(first.get("program").get("title").asString()).isEqualTo("Pré-incubation");
        assertThat(first.get("cohort").get("name").asString()).isEqualTo("Cohorte A");
        assertThat(first.get("currentStep").get("title").asString()).isEqualTo("Idée");
        assertThat(first.get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(first.get("lateCount").asInt()).isEqualTo(1);
        assertThat(first.get("holders").get(0).get("firstName").asString()).isEqualTo("Fatou");
        assertThat(first.get("coaches").size()).isEqualTo(1);
        // « Problème » (J+5) est en retard pour les deux projets de la cohorte A
        assertThat(mine.get("counts").get("late").asInt()).isEqualTo(2);

        assertThat(names(get(admin, "/projects?late=true", 200))).containsExactly("AgriFresh", "SunuPay");
        assertThat(names(get(admin, "/projects?programId=" + programA, 200))).containsExactly("AgriFresh", "SunuPay");
        assertThat(names(get(admin, "/projects?cohortId=" + cohortA + "&q=agri", 200))).containsExactly("AgriFresh");
        // Recherche sur le porteur, sans accents ni casse
        assertThat(names(get(admin, "/projects?q=SENE", 200))).containsExactly("SunuPay");
        assertThat(names(get(admin, "/projects?status=COMPLETED", 200))).isEmpty();
        assertThat(names(get(admin, "/projects?status=IN_PROGRESS&status=DROPPED", 200))).hasSize(3);

        // Un seul paramètre (découpé par Spring) ou plusieurs : même résultat
        assertThat(names(get(admin, "/projects?sort=progress,asc", 200))).hasSize(3);
        JsonNode sorted = get(admin, "/projects?sort=cohort,desc&sort=name,desc&size=2&page=0", 200);
        assertThat(names(sorted)).containsExactly("=Kaay", "SunuPay");
        assertThat(sorted.get("page").get("totalPages").asInt()).isEqualTo(2);
        assertThat(names(get(admin, "/projects?sort=cohort,desc&sort=name,desc&size=2&page=1", 200))).containsExactly("AgriFresh");

        get(admin, "/projects?sort=holders", 400);
        get(admin, "/projects?size=500", 422);
        Account fatou = invite(admin, "PARTICIPANT");
        get(fatou, "/projects", 403);
    }

    @Test
    void l_export_reprend_les_filtres_et_les_colonnes() throws Exception {
        MvcResult result = perform(getRequest(org(admin, "/projects/export.csv?sort=name&columns=name&columns=holders&columns=lateCount")),
                admin.accessToken(), null, 200);
        assertThat(result.getResponse().getContentType()).startsWith("text/csv");
        assertThat(result.getResponse().getHeader("Content-Disposition")).contains("projets-").contains(".csv");
        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        String[] lines = csv.substring(1).split("\r\n");
        assertThat(csv).startsWith("﻿");
        assertThat(lines[0]).isEqualTo("Projet;Porteurs;Activités en retard");
        // Une valeur qui ressemble à une formule est neutralisée
        assertThat(lines[1]).isEqualTo("'=Kaay;Awa Fall;0");
        assertThat(lines[2]).isEqualTo("AgriFresh;Fatou Ndiaye;1");
        assertThat(lines).hasSize(4);

        MvcResult coachExport = perform(getRequest(org(coach, "/projects/export.csv")), coach.accessToken(), null, 200);
        String coachCsv = new String(coachExport.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(coachCsv.substring(1).split("\r\n")[0]).isEqualTo("Projet;Programme;Cohorte;Étape en cours;Progression (%);Statut");
        assertThat(coachCsv).doesNotContain("Kaay");

        perform(getRequest(org(admin, "/projects/export.csv?columns=secret")), admin.accessToken(), null, 422);
    }

    private static List<String> names(JsonNode list) {
        List<String> names = new ArrayList<>();
        list.get("items").forEach(i -> names.add(i.get("name").asString()));
        return names;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private void joinCohort(String cohortId, String projectName, String firstName, String lastName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"%s\",\"password\":\"%s\"}".formatted(firstName, lastName, PASSWORD), 200));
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
}
