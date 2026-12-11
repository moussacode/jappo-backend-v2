package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Profil public d'un coach : brouillon, publication, page sans compte (docs/api.md, § 8.17). */
class CoachProfileFlowTest extends IntegrationTest {

    private Account coach(String first) throws Exception {
        String email = uniqueEmail("coach");
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"%s","lastName":"Ba","email":"%s","password":"%s","kind":"COACH"}
                """.formatted(first, email, PASSWORD), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 204);
        Account account = login(email, PASSWORD);
        String orgId = json(perform(get("/api/v1/me"), account.accessToken(), null, 200))
                .get("memberships").get(0).get("organizationId").asString();
        return new Account(email, account.accessToken(), account.refreshCookie(), java.util.UUID.fromString(orgId), null);
    }

    private static String body(String slug, String headline, String specialities, boolean published) {
        return """
                {"slug":"%s","headline":%s,"bio":"Dix ans dans l'agro.","city":"Thiès","countryCode":"sn",
                 "specialities":[%s],"languages":["fr","wo"],"online":true,"onsite":true,
                 "whatsapp":"+221 77 123 45 67","linkedinUrl":"","published":%s}
                """.formatted(slug, headline == null ? "null" : "\"" + headline + "\"", specialities, published);
    }

    @Test
    void le_coach_publie_son_profil_et_la_page_se_lit_sans_compte() throws Exception {
        Account coach = coach("Mariama");
        JsonNode draft = json(perform(get(org(coach, "/coach-profile")), coach.accessToken(), null, 200));
        assertThat(draft.get("saved").asBoolean()).isFalse();
        assertThat(draft.get("published").asBoolean()).isFalse();
        String slug = "mariama-" + System.nanoTime() % 100000;

        // Enregistré sans être publié : la page n'existe pas encore
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), body(slug, null, "", false), 200);
        perform(get("/api/v1/public/coaches/" + slug), null, null, 404);

        // Publier demande une accroche et une spécialité
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), body(slug, null, "\"FINANCE\"", true), 422);
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), body(slug, "Coach finance", "", true), 422);
        JsonNode saved = json(perform(put(org(coach, "/coach-profile")), coach.accessToken(),
                body(slug, "Coach finance", "\"FINANCE\",\"AGRIBUSINESS\"", true), 200));
        assertThat(saved.get("published").asBoolean()).isTrue();

        JsonNode page = json(perform(get("/api/v1/public/coaches/" + slug), null, null, 200));
        assertThat(page.get("firstName").asString()).isEqualTo("Mariama");
        assertThat(page.get("countryCode").asString()).isEqualTo("SN");
        assertThat(page.get("specialities")).hasSize(2);
        assertThat(page.get("languages").get(1).asString()).isEqualTo("wo");

        // Dépublier : la page disparaît
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), body(slug, "Coach finance", "\"FINANCE\"", false), 200);
        perform(get("/api/v1/public/coaches/" + slug), null, null, 404);
    }

    @Test
    void l_adresse_est_unique_et_bien_formee() throws Exception {
        Account first = coach("Awa");
        Account second = coach("Fatou");
        String slug = "awa-" + System.nanoTime() % 100000;
        perform(put(org(first, "/coach-profile")), first.accessToken(), body(slug, null, "", false), 200);
        perform(put(org(second, "/coach-profile")), second.accessToken(), body(slug, null, "", false), 409);
        perform(put(org(second, "/coach-profile")), second.accessToken(), body("Pas Bon!", null, "", false), 422);
        perform(put(org(second, "/coach-profile")), second.accessToken(), body("fatou-x", null, "\"INCONNUE\"", false), 422);
    }

    @Test
    void une_structure_classique_n_a_pas_de_profil_coach() throws Exception {
        Account admin = signupAdmin("Kër Incubateur");
        perform(get(org(admin, "/coach-profile")), admin.accessToken(), null, 404);
        Account facilitator = invite(admin, "FACILITATOR");
        perform(get(org(facilitator, "/coach-profile")), facilitator.accessToken(), null, 403);
    }
}
