package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.jappo.auth.app.SuperAdminProperties;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Annuaire « Trouver un coach » et modération par la console (docs/api.md, § 8.20). */
class CoachDirectoryFlowTest extends IntegrationTest {

    @Autowired
    private SuperAdminProperties superAdmin;

    @Test
    void l_annuaire_montre_les_coachs_publies_et_la_console_les_masque() throws Exception {
        String email = uniqueEmail("coach");
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"Awa","lastName":"Ndiaye","email":"%s","password":"%s","kind":"COACH"}
                """.formatted(email, PASSWORD), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account account = login(email, PASSWORD);
        String orgId = json(perform(get("/api/v1/me"), account.accessToken(), null, 200))
                .get("memberships").get(0).get("organizationId").asString();
        Account coach = new Account(email, account.accessToken(), account.refreshCookie(), UUID.fromString(orgId), null);
        String word = "baobab" + System.nanoTime() % 1000000;
        String slug = "awa-" + System.nanoTime() % 100000;
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), """
                {"slug":"%s","headline":"Coach finance %s","bio":"","city":"Thiès","countryCode":"sn",
                 "specialities":["FINANCE"],"languages":["fr","wo"],"online":true,"onsite":false,
                 "whatsapp":"+221 77 123 45 67","linkedinUrl":"","published":true}
                """.formatted(slug, word), 200);
        JsonNode offer = json(perform(post(org(coach, "/offers")), coach.accessToken(), """
                {"kind":"ONE_TO_ONE","title":"Premier échange %s","online":true,"durationMinutes":30,"currency":"XOF","capacity":1}
                """.formatted(word), 201));
        String offerId = offer.get("id").asString();
        Instant soon = clock.instant().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        perform(post(org(coach, "/offers/" + offerId + "/slots")), coach.accessToken(), "{\"startsAt\":[\"" + soon + "\"]}", 200);
        perform(put(org(coach, "/offers/" + offerId + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);

        // Le numéro WhatsApp ne sort plus sur la page publique : on discute dans JAPPO
        assertThat(json(perform(get("/api/v1/public/coaches/" + slug), null, null, 200)).has("whatsapp")).isFalse();

        JsonNode found = json(perform(get("/api/v1/public/coaches?q=" + word), null, null, 200)).get("items");
        assertThat(found).hasSize(1);
        assertThat(found.get(0).get("freeIntro").asBoolean()).isTrue();
        assertThat(found.get(0).get("offers").asInt()).isEqualTo(1);
        assertThat(found.get(0).get("nextAt").asString()).isEqualTo(soon.toString());
        assertThat(json(perform(get("/api/v1/public/coaches?q=thies " .strip() + "&speciality=FINANCE&language=wo"), null, null, 200))
                .get("items").size()).isPositive();
        assertThat(json(perform(get("/api/v1/public/coaches?q=" + word + "&speciality=LEGAL"), null, null, 200)).get("items")).isEmpty();
        assertThat(json(perform(get("/api/v1/public/coaches?q=" + word + "&format=ONSITE"), null, null, 200)).get("items")).isEmpty();
        assertThat(json(perform(get("/api/v1/public/offers?q=" + word + "&kind=ONE_TO_ONE&free=true"), null, null, 200)).get("items")).hasSize(1);

        // La console masque le profil : plus de page, plus d'annuaire, ni ses offres
        Account root = login(superAdmin.email(), superAdmin.password());
        String profileId = json(perform(get("/api/v1/admin/coaches?q=" + slug), root.accessToken(), null, 200))
                .get("items").get(0).get("id").asString();
        perform(get("/api/v1/admin/coaches"), coach.accessToken(), null, 403);
        perform(put("/api/v1/admin/coaches/" + profileId + "/hidden"), root.accessToken(), "{\"hidden\":true,\"reason\":\"Faux profil\"}", 204);
        perform(get("/api/v1/public/coaches/" + slug), null, null, 404);
        assertThat(json(perform(get("/api/v1/public/coaches?q=" + word), null, null, 200)).get("items")).isEmpty();
        assertThat(json(perform(get("/api/v1/public/offers?q=" + word), null, null, 200)).get("items")).isEmpty();
        assertThat(json(perform(get("/api/v1/admin/audit"), root.accessToken(), null, 200)).get("items").get(0).get("action").asString())
                .isEqualTo("COACH_PROFILE_HIDDEN");
        perform(put("/api/v1/admin/coaches/" + profileId + "/hidden"), root.accessToken(), "{\"hidden\":false}", 204);
        perform(get("/api/v1/public/coaches/" + slug), null, null, 200);

        // Une offre masquée seule disparaît, le coach reste
        perform(put("/api/v1/admin/coach-offers/" + offerId + "/hidden"), root.accessToken(), "{\"hidden\":true,\"reason\":\"Trompeuse\"}", 204);
        perform(get("/api/v1/public/offers/" + offer.get("slug").asString()), null, null, 404);
        assertThat(json(perform(get("/api/v1/public/coaches?q=" + word), null, null, 200)).get("items").get(0).get("offers").asInt()).isZero();
    }
}
