package sn.jappo.cohort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Fiche du projet, logo et co-porteurs (docs/api.md, § 8.5). */
class ProjectFlowTest extends IntegrationTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R', 0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0};

    private Account admin;
    private Account coach;
    private Account fatou;
    private String cohort;
    private String project;

    @BeforeEach
    void cohorte() throws Exception {
        admin = signupAdmin("Projets");
        coach = invite(admin, "FACILITATOR");
        String program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today(), today().plusDays(80), coach.memberId()), 201));
        fatou = joinCohort("AgriFresh");
        project = get(fatou, "/my-journey", 200).get("items").get(0).get("project").get("id").asString();
    }

    @Test
    void les_porteurs_tiennent_la_fiche() throws Exception {
        JsonNode mine = get(fatou, "/my-journey", 200).get("items").get(0);
        assertThat(mine.get("canEditProject").asBoolean()).isTrue();
        int version = mine.get("project").get("version").asInt();

        JsonNode updated = patch(fatou, "/projects/" + project, """
                {"version":%d,"name":"AgriFresh","tagline":"Des légumes frais livrés en 24 h","sector":"Agriculture",
                 "city":"Thiès","website":"agrifresh.sn","description":"Une plateforme qui relie maraîchers et restaurants."}
                """.formatted(version), 200);
        assertThat(updated.get("tagline").asString()).isEqualTo("Des légumes frais livrés en 24 h");
        assertThat(updated.get("website").asString()).isEqualTo("https://agrifresh.sn");

        // Version dépassée : on n'écrase pas les changements d'un autre porteur
        patch(fatou, "/projects/" + project, "{\"version\":%d,\"name\":\"Autre\"}".formatted(version), 409);
        patch(fatou, "/projects/" + project, "{\"version\":%d,\"name\":\" \"}".formatted(updated.get("version").asInt()), 422);
        patch(fatou, "/projects/" + project, "{\"version\":%d,\"name\":\"A\",\"website\":\"pas un site\"}".formatted(updated.get("version").asInt()), 422);

        // Le coach voit la fiche mais ne la modifie pas ; un autre entrepreneur ne la voit pas
        JsonNode seen = get(coach, "/projects/" + project, 200);
        assertThat(seen.get("project").get("city").asString()).isEqualTo("Thiès");
        assertThat(seen.get("canEditProject").asBoolean()).isFalse();
        patch(coach, "/projects/" + project, "{\"version\":0,\"name\":\"X\"}", 403);
        Account other = joinCohort("SunuPay");
        get(other, "/projects/" + project + "/team", 404);
        assertThat(get(admin, "/projects/" + project, 200).get("canEditProject").asBoolean()).isTrue();
    }

    @Test
    void logo_du_projet() throws Exception {
        String png = upload(fatou, "logo.png", PNG).get("id").asString();
        String pdf = upload(fatou, "doc.pdf", "%PDF-1.4\n%%EOF\n".getBytes()).get("id").asString();
        put(fatou, "/projects/" + project + "/logo", "{\"fileId\":\"" + pdf + "\"}", 422);
        assertThat(put(fatou, "/projects/" + project + "/logo", "{\"fileId\":\"" + png + "\"}", 200).get("hasLogo").asBoolean()).isTrue();

        MvcResult logo = perform(getRequest(org(coach, "/projects/" + project + "/logo")), coach.accessToken(), null, 200);
        assertThat(logo.getResponse().getContentType()).isEqualTo("image/png");
        assertThat(logo.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(read(perform(deleteRequest(org(fatou, "/projects/" + project + "/logo")), fatou.accessToken(), null, 200))
                .get("hasLogo").asBoolean()).isFalse();
    }

    @Test
    void co_porteurs() throws Exception {
        // Un nouveau venu invité par Fatou rejoint le projet (sans nouvelle participation)
        String email = uniqueEmail("associe");
        post(fatou, "/projects/" + project + "/holder-invitations", "{\"email\":\"" + email + "\"}", 201);
        assertThat(mailer.to(email).getLast().subject()).contains("vous invite à rejoindre le projet AgriFresh");
        post(fatou, "/projects/" + project + "/holder-invitations", "{\"email\":\"" + email + "\"}", 409);
        JsonNode team = get(fatou, "/projects/" + project + "/team", 200);
        assertThat(team.get("invitations").size()).isEqualTo(1);

        JsonNode info = read(perform(getRequest("/api/v1/invitations/" + mailer.lastToken(email, "/invitation/")), null, null, 200));
        assertThat(info.get("projectName").asString()).isEqualTo("AgriFresh");
        Account moussa = accept(email, "Moussa");
        JsonNode his = get(moussa, "/my-journey", 200).get("items");
        assertThat(his.size()).isEqualTo(1);
        assertThat(his.get(0).get("project").get("id").asString()).isEqualTo(project);
        assertThat(get(fatou, "/projects/" + project + "/team", 200).get("holders").size()).isEqualTo(2);
        assertThat(get(fatou, "/notifications", 200).get("items").get(0).get("payload").get("title").asString())
                .isEqualTo("Moussa Ndiaye a rejoint votre projet");

        // Un entrepreneur déjà membre accepte une fois connecté ; un coach ne peut pas être porteur
        Account other = joinCohort("SunuPay");
        post(fatou, "/projects/" + project + "/holder-invitations", "{\"email\":\"" + other.email() + "\"}", 201);
        String token = mailer.lastToken(other.email(), "/invitation/");
        perform(postRequest("/api/v1/invitations/" + token + "/accept"), other.accessToken(), "{}", 200);
        assertThat(get(other, "/my-journey", 200).get("items").size()).isEqualTo(2);
        post(fatou, "/projects/" + project + "/holder-invitations", "{\"email\":\"" + coach.email() + "\"}", 409);

        // Retirer un co-porteur ; le dernier reste
        perform(deleteRequest(org(fatou, "/projects/" + project + "/holders/" + other.memberId())), fatou.accessToken(), null, 204);
        perform(deleteRequest(org(fatou, "/projects/" + project + "/holders/" + moussa.memberId())), fatou.accessToken(), null, 204);
        perform(deleteRequest(org(fatou, "/projects/" + project + "/holders/" + fatou.memberId())), fatou.accessToken(), null, 409);

        // Annuler une invitation en attente
        String pending = id(post(fatou, "/projects/" + project + "/holder-invitations", "{\"email\":\"" + uniqueEmail("x") + "\"}", 201));
        perform(deleteRequest(org(fatou, "/projects/" + project + "/holder-invitations/" + pending)), fatou.accessToken(), null, 204);
        assertThat(get(fatou, "/projects/" + project + "/team", 200).get("invitations").size()).isZero();
    }

    // ------------------------------------------------------------------ outils

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private Account joinCohort(String projectName) throws Exception {
        String email = uniqueEmail("porteur");
        post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohort, projectName), 201);
        return accept(email, "Fatou");
    }

    private Account accept(String email, String firstName) throws Exception {
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode body = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(firstName, PASSWORD), 200));
        return new Account(email, body.get("accessToken").asString(), null, admin.organizationId(), UUID.fromString(body.get("memberId").asString()));
    }

    private JsonNode upload(Account who, String name, byte[] content) throws Exception {
        var request = multipart(org(who, "/files")).file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(201);
        return json(result);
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

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }
}
