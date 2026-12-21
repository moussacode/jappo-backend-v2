package sn.jappo.auth;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Photo de profil : envoi, lecture par soi et par les membres de sa structure, retrait. */
class AccountPhotoFlowTest extends IntegrationTest {

    /** Le plus petit PNG valide (1 × 1 pixel). */
    private static final byte[] PNG = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private MvcResult upload(Account who, String name, byte[] content) throws Exception {
        var request = multipart(HttpMethod.PUT, "/api/v1/me/photo").file(new MockMultipartFile("file", name, "image/png", content))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        return mvc.perform(request).andReturn();
    }

    @Test
    void envoyer_voir_et_retirer_sa_photo() throws Exception {
        Account admin = signupAdmin("Photos");
        Account coach = invite(admin, "FACILITATOR");

        JsonNode before = json(perform(getRequest("/api/v1/me"), coach.accessToken(), null, 200));
        assertThat(before.get("photoVersion").isNull()).isTrue();
        perform(getRequest("/api/v1/me/photo"), coach.accessToken(), null, 204);
        perform(getRequest(org(admin, "/members/" + coach.memberId() + "/photo")), admin.accessToken(), null, 204);

        MvcResult sent = upload(coach, "moi.png", PNG);
        assertThat(sent.getResponse().getStatus()).as(sent.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(json(sent).get("photoVersion").isNumber()).isTrue();

        MvcResult mine = perform(getRequest("/api/v1/me/photo"), coach.accessToken(), null, 200);
        assertThat(mine.getResponse().getContentType()).isEqualTo("image/png");
        assertThat(mine.getResponse().getContentAsByteArray()).isEqualTo(PNG);
        assertThat(mine.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");

        // Un autre membre de la structure la voit ; une autre structure, non.
        MvcResult seen = perform(getRequest(org(admin, "/members/" + coach.memberId() + "/photo")), admin.accessToken(), null, 200);
        assertThat(seen.getResponse().getContentAsByteArray()).isEqualTo(PNG);
        Account stranger = signupAdmin("Ailleurs");
        perform(getRequest("/api/v1/orgs/" + stranger.organizationId() + "/members/" + coach.memberId() + "/photo"), stranger.accessToken(), null, 404);

        perform(deleteRequest("/api/v1/me/photo"), coach.accessToken(), null, 200);
        perform(getRequest("/api/v1/me/photo"), coach.accessToken(), null, 204);
    }

    @Test
    void refuse_ce_qui_n_est_pas_une_image() throws Exception {
        Account admin = signupAdmin("Pas une image");
        MvcResult refused = upload(admin, "photo.png", "<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8));
        assertThat(refused.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(refused).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        MvcResult tooBig = upload(admin, "grande.png", new byte[2 * 1024 * 1024]);
        assertThat(tooBig.getResponse().getStatus()).isEqualTo(413);
    }
}
