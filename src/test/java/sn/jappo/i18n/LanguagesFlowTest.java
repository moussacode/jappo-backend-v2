package sn.jappo.i18n;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Langues : celle du compte, celle de la structure, et la langue de la requête à la création. */
class LanguagesFlowTest extends IntegrationTest {

    @Test
    void une_inscription_en_anglais_cree_un_compte_et_une_structure_en_anglais() throws Exception {
        String email = uniqueEmail("admin");
        perform(postRequest("/api/v1/auth/signup").header(HttpHeaders.ACCEPT_LANGUAGE, "en-GB,en;q=0.9"), null, """
                {"firstName":"Grace","lastName":"Mensah","email":"%s","password":"%s","organizationName":"Accra Hub"}
                """.formatted(email, PASSWORD), 202);
        perform(postRequest("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account grace = login(email, PASSWORD);
        JsonNode me = json(perform(getRequest("/api/v1/me"), grace.accessToken(), null, 200));
        assertThat(me.get("locale").asString()).isEqualTo("en");
        String orgId = me.get("memberships").get(0).get("organizationId").asString();
        assertThat(json(perform(getRequest("/api/v1/orgs/" + orgId), grace.accessToken(), null, 200))
                .get("defaultLocale").asString()).isEqualTo("en");
    }

    @Test
    void chacun_choisit_sa_langue_et_l_admin_celle_de_la_structure() throws Exception {
        Account admin = signupAdmin("Kër Langues");
        assertThat(json(perform(getRequest("/api/v1/me"), admin.accessToken(), null, 200)).get("locale").asString()).isEqualTo("fr");

        // La langue seule, sans toucher au nom ; une langue inconnue est refusée
        JsonNode me = json(perform(patchRequest("/api/v1/me"), admin.accessToken(), "{\"locale\":\"en\"}", 200));
        assertThat(me.get("locale").asString()).isEqualTo("en");
        assertThat(me.get("firstName").asString()).isEqualTo("Awa");
        perform(patchRequest("/api/v1/me"), admin.accessToken(), "{\"locale\":\"de\"}", 422);
        perform(patchRequest("/api/v1/me"), admin.accessToken(), "{\"firstName\":\"  \"}", 422);

        JsonNode org = json(perform(patchRequest(org(admin, "")), admin.accessToken(), "{\"defaultLocale\":\"en\"}", 200));
        assertThat(org.get("defaultLocale").asString()).isEqualTo("en");
        perform(patchRequest(org(admin, "")), admin.accessToken(), "{\"defaultLocale\":\"de\"}", 422);

        // Étape 49 : wolof et shingazidja sont des langues de JAPPO, et les erreurs suivent la langue
        assertThat(json(perform(patchRequest(org(admin, "")), admin.accessToken(), "{\"defaultLocale\":\"wo\"}", 200))
                .get("defaultLocale").asString()).isEqualTo("wo");
        assertThat(json(perform(patchRequest("/api/v1/me"), admin.accessToken(), "{\"locale\":\"zdj\"}", 200))
                .get("locale").asString()).isEqualTo("zdj");
        String refused = perform(patchRequest("/api/v1/me").header(HttpHeaders.ACCEPT_LANGUAGE, "wo"), admin.accessToken(),
                "{\"locale\":\"de\"}", 422).getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(refused).contains("Làkk bii nanguwuñu ko.");

        // Une invitation acceptée depuis un navigateur en anglais crée un compte en anglais
        String email = uniqueEmail("coach");
        perform(postRequest(org(admin, "/invitations")), admin.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"FACILITATOR\"}]}".formatted(email), 201);
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept").header(HttpHeaders.ACCEPT_LANGUAGE, "en"),
                null, "{\"firstName\":\"Kwame\",\"lastName\":\"Boateng\",\"password\":\"%s\"}".formatted(PASSWORD), 200));
        JsonNode coach = json(perform(getRequest("/api/v1/me"), accepted.get("accessToken").asString(), null, 200));
        assertThat(coach.get("locale").asString()).isEqualTo("en");
    }
}
