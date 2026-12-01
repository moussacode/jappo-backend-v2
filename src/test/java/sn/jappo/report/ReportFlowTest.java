package sn.jappo.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Rapports et exports pour les bailleurs (docs/api.md, § 8.14). */
class ReportFlowTest extends IntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    private sn.jappo.support.TestConfig.FakeLlm llm;

    private Account admin;
    private Account coach;
    private Account otherCoach;
    private Account fatou;
    private String program;
    private String cohortA;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Rapports");
        coach = invite(admin, "FACILITATOR");
        otherCoach = invite(admin, "FACILITATOR");
        program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Séance de cadrage\",\"kind\":\"SESSION\"}", 201);
        cohortA = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(5), today().plusDays(80), coach.memberId()), 201));
        String cohortB = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(5), today().plusDays(80), otherCoach.memberId()), 201));
        fatou = joinCohort(cohortA, "AgriFresh", "Fatou");
        joinCohort(cohortA, "Kër Couture", "Awa");
        joinCohort(cohortB, "Sunu Lait", "Khady");
    }

    @Test
    void le_coach_obtient_le_rapport_de_sa_cohorte_et_l_exporte() throws Exception {
        // Une séance tenue il y a une heure, pour toute la cohorte : Fatou est venue, Awa non
        String past = clock.instant().minus(Duration.ofHours(2)).toString();
        String meeting = id(post(coach, "/meetings", """
                {"plan":{"title":"Atelier pitch","startsAt":"%s","durationMinutes":90,"mode":"ONLINE","audience":"COHORT"},
                 "cohortId":"%s","participantIds":[]}""".formatted(past, cohortA), 201));
        post(fatou, "/meetings/" + meeting + "/join", null, 200);
        // Une séance à venir ne compte pas
        post(coach, "/meetings", """
                {"plan":{"title":"Plus tard","startsAt":"%s","durationMinutes":60,"mode":"ONLINE","audience":"COHORT"},
                 "cohortId":"%s","participantIds":[]}""".formatted(clock.instant().plus(Duration.ofDays(2)), cohortA), 201);

        JsonNode report = get(coach, "/cohorts/" + cohortA + "/report", 200);
        assertThat(report.get("title").asString()).isEqualTo("Cohorte A");
        assertThat(report.get("programTitle").asString()).isEqualTo("Pré-incubation");
        JsonNode summary = report.get("summary");
        assertThat(summary.get("projects").asInt()).isEqualTo(2);
        assertThat(summary.get("inProgress").asInt()).isEqualTo(2);
        assertThat(summary.get("meetingsHeld").asInt()).isEqualTo(1);
        assertThat(summary.get("meetingHours").asInt()).isEqualTo(2);
        assertThat(summary.get("attendanceRate").asInt()).isEqualTo(50);
        assertThat(report.get("projects")).hasSize(2);
        JsonNode agrifresh = report.get("projects").get(0);
        assertThat(agrifresh.get("projectName").asString()).isEqualTo("AgriFresh");
        assertThat(agrifresh.get("holders").get(0).asString()).isEqualTo("Fatou Nom");
        assertThat(agrifresh.get("meetingsInvited").asInt()).isEqualTo(1);
        assertThat(agrifresh.get("meetingsAttended").asInt()).isEqualTo(1);
        assertThat(report.get("projects").get(1).get("meetingsAttended").asInt()).isZero();
        assertThat(report.get("meetings").get(0).get("present").asInt()).isEqualTo(1);
        assertThat(report.get("steps").get(0).get("title").asString()).isEqualTo("Idée");

        // Excel : un vrai classeur, avec ses quatre feuilles
        MvcResult xlsx = perform(getRequest(org(coach, "/cohorts/" + cohortA + "/report/export?format=xlsx")), coach.accessToken(), null, 200);
        assertThat(xlsx.getResponse().getContentType()).startsWith("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(xlsx.getResponse().getHeader("Content-Disposition")).contains("rapport-cohorte-a-");
        Map<String, String> files = unzip(xlsx.getResponse().getContentAsByteArray());
        assertThat(files).containsKeys("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet4.xml");
        assertThat(files.get("xl/workbook.xml")).contains("Synthèse", "Projets", "Séances", "Étapes");
        assertThat(files.get("xl/worksheets/sheet2.xml")).contains("AgriFresh", "Kër Couture", "Fatou Nom");
        assertThat(files.get("xl/worksheets/sheet3.xml")).contains("Atelier pitch").doesNotContain("Plus tard");

        // CSV : pour Excel en français
        MvcResult csv = perform(getRequest(org(coach, "/cohorts/" + cohortA + "/report/export?format=csv")), coach.accessToken(), null, 200);
        String text = new String(csv.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(text).startsWith("﻿Cohorte;Projet;Porteurs;");
        assertThat(text).contains("Cohorte A;AgriFresh;Fatou Nom;");
        perform(getRequest(org(coach, "/cohorts/" + cohortA + "/report/export?format=pdf")), coach.accessToken(), null, 422);

        // La synthèse rédigée : l'assistant ne reçoit que les chiffres du rapport
        MvcResult narrative = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post(org(coach, "/cohorts/" + cohortA + "/report/narrative"))
                        .header("Authorization", "Bearer " + coach.accessToken()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        narrative.getAsyncResult(10_000);
        assertThat(narrative.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("event:delta", "event:done");
        String data = llm.lastPrompt.get(1).content();
        assertThat(data).contains("Projets suivis : 2", "AgriFresh", "Atelier pitch", "taux de présence 50 %");
        // Relue, elle part dans le classeur, en première feuille
        MvcResult withText = perform(postRequest(org(coach, "/cohorts/" + cohortA + "/report/export")), coach.accessToken(),
                "{\"format\":\"xlsx\",\"narrative\":\"Périmètre : deux projets suivis.\\n\\nAccompagnement : une séance.\"}", 200);
        Map<String, String> book = unzip(withText.getResponse().getContentAsByteArray());
        assertThat(book.get("xl/workbook.xml")).contains("Synthèse rédigée");
        assertThat(book.get("xl/worksheets/sheet1.xml")).contains("Périmètre : deux projets suivis.", "Accompagnement : une séance.");
        assertThat(book).containsKey("xl/worksheets/sheet5.xml");
    }

    @Test
    void chacun_ne_voit_que_son_perimetre() throws Exception {
        get(otherCoach, "/cohorts/" + cohortA + "/report", 404);
        get(fatou, "/cohorts/" + cohortA + "/report", 403);
        // Le programme : l'admin voit les deux cohortes, un coach la sienne
        assertThat(get(admin, "/programs/" + program + "/report", 200).get("summary").get("projects").asInt()).isEqualTo(3);
        JsonNode mine = get(otherCoach, "/programs/" + program + "/report", 200);
        assertThat(mine.get("cohorts")).hasSize(1);
        assertThat(mine.get("projects").get(0).get("projectName").asString()).isEqualTo("Sunu Lait");
    }

    private static Map<String, String> unzip(byte[] bytes) throws Exception {
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        return files;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private Account joinCohort(String cohortId, String projectName, String firstName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"Nom\",\"password\":\"%s\"}".formatted(firstName, PASSWORD), 200));
        return new Account(email, accepted.get("accessToken").asString(), null,
                java.util.UUID.fromString(accepted.get("organizationId").asString()),
                java.util.UUID.fromString(accepted.get("memberId").asString()));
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
