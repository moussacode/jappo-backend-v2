package sn.jappo.organization;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Profil de la structure, logo et seuils d'alerte (docs/api.md, § 8.2 ; docs/produit.md, § 6.9). */
class OrganizationProfileFlowTest extends IntegrationTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R', 0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0};

    private Account admin;
    private Account coach;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Kër Profil");
        coach = invite(admin, "FACILITATOR");
    }

    @Test
    void profil_complet_puis_champs_effaces() throws Exception {
        JsonNode updated = patch(admin, "", """
                {"type":"INCUBATOR","foundedYear":2019,"address":"Rue 10, Point E","linkedinUrl":"https://www.linkedin.com/company/ker",
                 "countryCode":"sn","city":"Dakar","phone":"+221 33 000 00 00"}""", 200);
        assertThat(updated.get("type").asString()).isEqualTo("INCUBATOR");
        assertThat(updated.get("foundedYear").asInt()).isEqualTo(2019);
        assertThat(updated.get("countryCode").asString()).isEqualTo("SN");
        assertThat(updated.get("hasLogo").asBoolean()).isFalse();

        // Une chaîne vide efface, 0 efface l'année ; null laisse tel quel
        JsonNode cleared = patch(admin, "", "{\"type\":\"\",\"foundedYear\":0,\"address\":\"\",\"countryCode\":\"\"}", 200);
        assertThat(cleared.get("type").isNull()).isTrue();
        assertThat(cleared.get("foundedYear").isNull()).isTrue();
        assertThat(cleared.get("address").isNull()).isTrue();
        assertThat(cleared.get("countryCode").isNull()).isTrue();
        assertThat(cleared.get("city").asString()).isEqualTo("Dakar");

        // Valeurs refusées ; un coach ne modifie pas le profil
        patch(admin, "", "{\"type\":\"BANQUE\"}", 422);
        patch(admin, "", "{\"foundedYear\":1850}", 422);
        patch(admin, "", "{\"foundedYear\":" + (LocalDate.now(clock).getYear() + 1) + "}", 422);
        patch(admin, "", "{\"linkedinUrl\":\"linkedin.com/ker\"}", 422);
        patch(admin, "", "{\"name\":\"  \"}", 422);
        patch(coach, "", "{\"city\":\"Thiès\"}", 403);
    }

    @Test
    void logo_de_la_structure() throws Exception {
        String png = upload(admin, "logo.png", PNG);
        String pdf = upload(admin, "doc.pdf", "%PDF-1.4\n%%EOF\n".getBytes());
        put(admin, "/logo", "{\"fileId\":\"" + pdf + "\"}", 422);
        assertThat(put(admin, "/logo", "{\"fileId\":\"" + png + "\"}", 200).get("hasLogo").asBoolean()).isTrue();

        // Tout membre le voit ; il apparaît dans les structures de la personne
        MvcResult logo = perform(getRequest(org(coach, "/logo")), coach.accessToken(), null, 200);
        assertThat(logo.getResponse().getContentType()).isEqualTo("image/png");
        assertThat(logo.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        JsonNode me = json(perform(getRequest("/api/v1/me"), coach.accessToken(), null, 200));
        assertThat(me.get("memberships").get(0).get("organizationHasLogo").asBoolean()).isTrue();

        // Seul l'admin le change ou le retire
        perform(putRequest(org(coach, "/logo")), coach.accessToken(), "{\"fileId\":\"" + png + "\"}", 403);
        assertThat(json(perform(deleteRequest(org(admin, "/logo")), admin.accessToken(), null, 200)).get("hasLogo").asBoolean()).isFalse();
        perform(getRequest(org(coach, "/logo")), coach.accessToken(), null, 404);
    }

    @Test
    void le_delai_de_retour_decide_quand_un_livrable_attend_trop() throws Exception {
        String program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Problème\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\"}", 201);
        String cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(2), today().plusDays(80), coach.memberId()), 201));
        Account fatou = joinCohort(cohort);
        JsonNode journey = get(fatou, "/my-journey").get("items").get(0);
        String enrollment = journey.get("enrollment").get("id").asString();
        String activity = journey.get("steps").get(0).get("activities").get(0).get("id").asString();
        post(fatou, "/enrollments/" + enrollment + "/deliverables/" + activity + "/submissions", "{\"text\":\"Voici\"}", 201);

        patch(admin, "", "{\"reviewDelayDays\":2}", 200);
        JsonNode review = reviewAlert(get(admin, "/home"));
        assertThat(review.get("days").asInt()).isZero();
        assertThat(review.get("overdue").asBoolean()).isFalse();

        // Trois jours plus tard, le livrable attend depuis plus que le délai
        clock.advance(Duration.ofDays(3));
        admin = relog(admin);
        review = reviewAlert(get(admin, "/home"));
        assertThat(review.get("days").asInt()).isEqualTo(3);
        assertThat(review.get("overdue").asBoolean()).isTrue();

        // L'aperçu des seuils : un projet en cours, un livrable qui attend depuis 3 jours
        JsonNode preview = get(admin, "/alert-preview");
        assertThat(preview.get("daysInStep").size()).isEqualTo(1);
        assertThat(preview.get("reviewWaitingDays").get(0).asInt()).isEqualTo(3);
        coach = relog(coach);
        perform(getRequest(org(coach, "/alert-preview")), coach.accessToken(), null, 403);
    }

    // ------------------------------------------------------------------ outils

    private static JsonNode reviewAlert(JsonNode home) {
        for (JsonNode a : home.get("alerts")) if (a.get("type").asString().equals("REVIEW")) return a;
        throw new AssertionError("Pas d'alerte REVIEW : " + home);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }

    private JsonNode get(Account who, String path) throws Exception {
        return json(perform(getRequest(org(who, path)), who.accessToken(), null, 200));
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return json(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode put(Account who, String path, String body, int status) throws Exception {
        return json(perform(putRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode patch(Account who, String path, String body, int status) throws Exception {
        return json(perform(patchRequest(org(who, path)), who.accessToken(), body, status));
    }

    private String upload(Account who, String name, byte[] content) throws Exception {
        var request = multipart(org(who, "/files")).file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(201);
        return json(result).get("id").asString();
    }

    /** Nouvelle connexion (le jeton d'accès expire quand l'horloge avance), même structure. */
    private Account relog(Account who) throws Exception {
        return new Account(who.email(), login(who.email(), PASSWORD).accessToken(), null, who.organizationId(), who.memberId());
    }

    /** Invite un entrepreneur dans la cohorte et lui fait accepter. */
    private Account joinCohort(String cohortId) throws Exception {
        String email = uniqueEmail("porteur");
        post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"AgriFresh"}]}
                """.formatted(email, cohortId), 201);
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode body = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(PASSWORD), 200));
        return new Account(email, body.get("accessToken").asString(), null, admin.organizationId(),
                java.util.UUID.fromString(body.get("memberId").asString()));
    }
}
