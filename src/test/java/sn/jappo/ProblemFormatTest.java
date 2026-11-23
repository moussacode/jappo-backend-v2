package sn.jappo;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Un seul format d'erreur (Problem Details), y compris pour les filtres de sécurité. */
class ProblemFormatTest extends IntegrationTest {

    private static void assertProblem(MvcResult result, int status, String code) throws Exception {
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
        JsonNode body = json(result);
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.get("code").asString()).isEqualTo(code);
        assertThat(body.get("type").asString()).isEqualTo("about:blank");
        assertThat(body.get("title").asString()).isNotBlank();
        assertThat(body.has("traceId")).isTrue();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("Exception", "at sn.jappo");
    }

    @Test
    void propriete_inconnue_400() throws Exception {
        assertProblem(perform(postRequest("/api/v1/auth/login"), null,
                "{\"email\":\"a@b.sn\",\"password\":\"x\",\"admin\":true}", 400), 400, "MALFORMED_REQUEST");
    }

    @Test
    void validation_422_avec_les_champs() throws Exception {
        MvcResult result = perform(postRequest("/api/v1/auth/signup"), null,
                "{\"firstName\":\"\",\"lastName\":\"B\",\"email\":\"pas-un-email\",\"password\":\"x\",\"organizationName\":\"X\"}", 422);
        assertProblem(result, 422, "VALIDATION_FAILED");
        assertThat(json(result).get("errors").findValuesAsString("field")).contains("firstName", "email");
    }

    @Test
    void non_connecte_401_et_structure_inconnue_404() throws Exception {
        assertProblem(perform(getRequest("/api/v1/me"), null, null, 401), 401, "UNAUTHENTICATED");
        Account admin = signupAdmin("Erreurs");
        assertProblem(perform(getRequest("/api/v1/orgs/00000000-0000-7000-8000-000000000000"), admin.accessToken(), null, 404),
                404, "NOT_FOUND");
    }

    @Test
    void tri_non_autorise_400() throws Exception {
        Account admin = signupAdmin("Tri");
        assertProblem(perform(getRequest(org(admin, "/members?sort=password")), admin.accessToken(), null, 400),
                400, "MALFORMED_REQUEST");
    }
}
