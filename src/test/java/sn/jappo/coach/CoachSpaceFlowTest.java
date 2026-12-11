package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Coach indépendant : inscription, espace pour un compte existant, type figé (docs/api.md, § 8.16). */
class CoachSpaceFlowTest extends IntegrationTest {

    @Test
    void un_coach_s_inscrit_et_arrive_dans_son_espace() throws Exception {
        String email = uniqueEmail("coach");
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"Mariama","lastName":"Ba","email":"%s","password":"%s","kind":"COACH"}
                """.formatted(email, PASSWORD), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 204);
        Account coach = login(email, PASSWORD);
        JsonNode membership = json(perform(get("/api/v1/me"), coach.accessToken(), null, 200)).get("memberships").get(0);
        assertThat(membership.get("organizationName").asString()).isEqualTo("Mariama Ba");
        assertThat(membership.get("organizationType").asString()).isEqualTo("COACH");
        assertThat(membership.get("role").asString()).isEqualTo("ADMIN");

        // Le type ne change pas par le profil
        String orgId = membership.get("organizationId").asString();
        JsonNode updated = json(perform(patchRequest("/api/v1/orgs/" + orgId), coach.accessToken(), "{\"type\":\"INCUBATOR\"}", 200));
        assertThat(updated.get("type").asString()).isEqualTo("COACH");
    }

    @Test
    void une_structure_garde_un_nom_obligatoire_et_ne_devient_pas_un_espace_coach() throws Exception {
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"Awa","lastName":"Diallo","email":"%s","password":"%s"}
                """.formatted(uniqueEmail("admin"), PASSWORD), 422);
        Account admin = signupAdmin("Kër Coachs");
        perform(patchRequest(org(admin, "")), admin.accessToken(), "{\"type\":\"COACH\"}", 422);
    }

    @Test
    void un_coach_deja_inscrit_cree_son_espace_une_seule_fois() throws Exception {
        Account admin = signupAdmin("Kër Incubateur");
        Account coach = invite(admin, "FACILITATOR");
        JsonNode created = json(perform(post("/api/v1/coach-space"), coach.accessToken(), "{}", 201));
        assertThat(created.get("organizationSlug").asString()).isNotBlank();
        perform(post("/api/v1/coach-space"), coach.accessToken(), "{\"name\":\"Autre\"}", 409);

        JsonNode memberships = json(perform(get("/api/v1/me"), coach.accessToken(), null, 200)).get("memberships");
        assertThat(memberships).hasSize(2);
        perform(post("/api/v1/coach-space"), null, "{}", 401);
    }
}
