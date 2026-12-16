package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.jappo.auth.app.SuperAdminProperties;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Avis sur les coachs, annuaire par pages et coachs proposés (docs/api.md, § 8.20, 8.22 et 8.23). */
class CoachReviewFlowTest extends IntegrationTest {

    @Autowired
    private SuperAdminProperties superAdmin;

    private Account signup(String first, String kind) throws Exception {
        String email = uniqueEmail(first.toLowerCase());
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"%s","lastName":"Diop","email":"%s","password":"%s","kind":"%s"}
                """.formatted(first, email, PASSWORD, kind), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        return relogin(email);
    }

    private Account relogin(String email) throws Exception {
        Account account = login(email, PASSWORD);
        JsonNode memberships = json(perform(get("/api/v1/me"), account.accessToken(), null, 200)).get("memberships");
        UUID orgId = memberships.isEmpty() ? null : UUID.fromString(memberships.get(0).get("organizationId").asString());
        return new Account(email, account.accessToken(), account.refreshCookie(), orgId, null);
    }

    @Test
    void seule_la_personne_qui_a_reserve_note_la_seance_une_fois_passee() throws Exception {
        Account coach = signup("Mariama", "COACH");
        String slug = "avis-" + System.nanoTime() % 100000;
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), """
                {"slug":"%s","headline":"Coach finance","bio":"","city":"Thiès","countryCode":"sn","specialities":["FINANCE"],
                 "languages":["fr"],"online":true,"onsite":false,"whatsapp":"","linkedinUrl":"","published":true}
                """.formatted(slug), 200);
        JsonNode offer = json(perform(post(org(coach, "/offers")), coach.accessToken(), """
                {"kind":"ONE_TO_ONE","title":"Plan de financement","online":true,"durationMinutes":60,"currency":"XOF","capacity":1}
                """, 201));
        Instant in2hours = clock.instant().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        JsonNode slot = json(perform(post(org(coach, "/offers/" + offer.get("id").asString() + "/slots")), coach.accessToken(),
                "{\"startsAt\":[\"" + in2hours + "\"]}", 200)).get("slots").get(0);
        perform(put(org(coach, "/offers/" + offer.get("id").asString() + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);

        Account fatou = signup("Fatou", "ACCOUNT");
        Account omar = signup("Omar", "ACCOUNT");
        perform(post("/api/v1/public/offers/" + offer.get("slug").asString() + "/bookings"), null, """
                {"slotId":"%s","name":"Fatou Diop","email":"%s","idempotencyKey":"%s"}
                """.formatted(slot.get("id").asString(), fatou.email(), UUID.randomUUID()), 201);
        String bookingId = json(perform(get("/api/v1/me/bookings"), fatou.accessToken(), null, 200)).get("items").get(0).get("id").asString();
        String review = "/api/v1/me/bookings/" + bookingId + "/review";

        // Avant la séance : trop tôt
        assertThat(json(perform(post(review), fatou.accessToken(), "{\"rating\":5}", 409)).get("code").asString()).isEqualTo("TOO_EARLY");

        clock.advance(Duration.ofDays(1));
        try {
            fatou = relogin(fatou.email());
            omar = relogin(omar.email());
            assertThat(json(perform(get("/api/v1/me/bookings"), fatou.accessToken(), null, 200)).get("items").get(0)
                    .get("reviewable").asBoolean()).isTrue();

            // Une autre personne ne note pas la séance de Fatou ; une note hors de 1 à 5 est refusée
            perform(post(review), omar.accessToken(), "{\"rating\":4}", 404);
            perform(post(review), fatou.accessToken(), "{\"rating\":6}", 422);

            int coachMails = mailer.to(coach.email()).size();
            perform(post(review), fatou.accessToken(), "{\"rating\":5,\"comment\":\"  Très clair, merci !  \"}", 201);
            assertThat(mailer.to(coach.email())).hasSize(coachMails + 1);
            assertThat(json(perform(post(review), fatou.accessToken(), "{\"rating\":3}", 409)).get("code").asString())
                    .isEqualTo("ALREADY_REVIEWED");
            JsonNode booking = json(perform(get("/api/v1/me/bookings"), fatou.accessToken(), null, 200)).get("items").get(0);
            assertThat(booking.get("myRating").asInt()).isEqualTo(5);
            assertThat(booking.get("reviewable").asBoolean()).isFalse();

            // Page publique : la note et l'avis, avec le prénom et l'initiale, jamais l'adresse
            var result = perform(get("/api/v1/public/coaches/" + slug + "/reviews"), null, null, 200);
            assertThat(result.getResponse().getContentAsString()).doesNotContain(fatou.email());
            JsonNode reviews = json(result);
            assertThat(reviews.get("average").asDouble()).isEqualTo(5.0);
            assertThat(reviews.get("count").asInt()).isEqualTo(1);
            assertThat(reviews.get("items").get(0).get("author").asString()).isEqualTo("Fatou D.");
            assertThat(reviews.get("items").get(0).get("comment").asString()).isEqualTo("Très clair, merci !");

            // L'annuaire, par pages, porte la note
            JsonNode page = json(perform(get("/api/v1/public/coaches?q=" + slug.substring(0, 4) + "&size=1"), null, null, 200));
            assertThat(page.get("page").get("size").asInt()).isEqualTo(1);
            JsonNode card = json(perform(get("/api/v1/public/coaches?speciality=FINANCE&size=100"), null, null, 200)).get("items");
            JsonNode mine = null;
            for (JsonNode c : card) if (c.get("slug").asString().equals(slug)) mine = c;
            assertThat(mine).isNotNull();
            assertThat(mine.get("rating").asDouble()).isEqualTo(5.0);
            assertThat(mine.get("reviewCount").asInt()).isEqualTo(1);
            perform(get("/api/v1/public/coaches?size=500"), null, null, 422);

            // Coachs proposés : selon les besoins de la fiche projet
            perform(put("/api/v1/me/client-profile"), omar.accessToken(), "{\"needs\":[\"FINANCE\"]}", 200);
            JsonNode suggestions = json(perform(get("/api/v1/me/suggested-coaches"), omar.accessToken(), null, 200)).get("items");
            JsonNode suggested = null;
            for (JsonNode s : suggestions) if (s.get("coach").get("slug").asString().equals(slug)) suggested = s;
            assertThat(suggested).isNotNull();
            assertThat(suggested.get("reason").asString()).isEqualTo("NEED");
            assertThat(suggested.get("codes").get(0).asString()).isEqualTo("FINANCE");

            // Favoris : les cartes, dans l'ordre des favoris
            perform(put("/api/v1/me/favorite-coaches/" + slug), omar.accessToken(), null, 204);
            JsonNode favorites = json(perform(get("/api/v1/me/favorite-coaches/cards"), omar.accessToken(), null, 200)).get("items");
            assertThat(favorites.get(0).get("slug").asString()).isEqualTo(slug);
            assertThat(json(perform(get("/api/v1/public/coach-countries"), null, null, 200)).get("items").size()).isPositive();

            // Console : l'équipe masque un avis abusif ; il ne compte plus
            Account root = login(superAdmin.email(), superAdmin.password());
            perform(get("/api/v1/admin/coach-reviews"), omar.accessToken(), null, 403);
            String reviewId = json(perform(get("/api/v1/admin/coach-reviews?q=" + slug), root.accessToken(), null, 200))
                    .get("items").get(0).get("id").asString();
            perform(put("/api/v1/admin/coach-reviews/" + reviewId + "/hidden"), root.accessToken(), "{\"hidden\":true,\"reason\":\"Insultant\"}", 204);
            JsonNode hidden = json(perform(get("/api/v1/public/coaches/" + slug + "/reviews"), null, null, 200));
            assertThat(hidden.get("count").asInt()).isZero();
            assertThat(hidden.get("items").size()).isZero();
        } finally {
            clock.advance(Duration.ofDays(-1));
        }
    }
}
