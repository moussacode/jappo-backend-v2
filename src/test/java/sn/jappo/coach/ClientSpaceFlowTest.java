package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** L'espace d'un entrepreneur inscrit : fiche projet, réservations par email, favoris (docs/api.md, § 8.22). */
class ClientSpaceFlowTest extends IntegrationTest {

    private Account signup(String first, String kind) throws Exception {
        String email = uniqueEmail(first.toLowerCase());
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"%s","lastName":"Diop","email":"%s","password":"%s","kind":"%s"}
                """.formatted(first, email, PASSWORD, kind), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account account = login(email, PASSWORD);
        JsonNode memberships = json(perform(get("/api/v1/me"), account.accessToken(), null, 200)).get("memberships");
        UUID orgId = memberships.isEmpty() ? null : UUID.fromString(memberships.get(0).get("organizationId").asString());
        return new Account(email, account.accessToken(), account.refreshCookie(), orgId, null);
    }

    @Test
    void fiche_projet_reservations_et_favoris_de_l_entrepreneur() throws Exception {
        // Un coach publié, un atelier avec une date dans 3 jours et une autre dans 10 heures
        Account coach = signup("Mariama", "COACH");
        String slug = "mariama-" + System.nanoTime() % 100000;
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), """
                {"slug":"%s","headline":"Coach finance","bio":"","city":"Thiès","countryCode":"sn","specialities":["FINANCE"],
                 "languages":["fr"],"online":true,"onsite":false,"whatsapp":"","linkedinUrl":"","published":true}
                """.formatted(slug), 200);
        JsonNode offer = json(perform(post(org(coach, "/offers")), coach.accessToken(), """
                {"kind":"WORKSHOP","title":"Atelier pitch","online":true,"durationMinutes":120,"currency":"XOF","capacity":5}
                """, 201));
        Instant in3days = clock.instant().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        Instant in10hours = clock.instant().plus(10, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        JsonNode slots = json(perform(post(org(coach, "/offers/" + offer.get("id").asString() + "/slots")), coach.accessToken(),
                "{\"startsAt\":[\"" + in3days + "\",\"" + in10hours + "\"]}", 200)).get("slots");
        perform(put(org(coach, "/offers/" + offer.get("id").asString() + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);
        String offerSlug = offer.get("slug").asString();

        Account fatou = signup("Fatou", "ACCOUNT");

        // Réservé sans compte, avant de s'inscrire (adresse en majuscules) : retrouvé dans son espace
        for (int i = 0; i < 2; i++) {
            perform(post("/api/v1/public/offers/" + offerSlug + "/bookings"), null, """
                    {"slotId":"%s","name":"Fatou Diop","email":"%s","idempotencyKey":"%s"}
                    """.formatted(slots.get(i).get("id").asString(), fatou.email().toUpperCase(), UUID.randomUUID()), 201);
        }
        JsonNode bookings = json(perform(get("/api/v1/me/bookings"), fatou.accessToken(), null, 200)).get("items");
        assertThat(bookings).hasSize(2);
        JsonNode later = bookings.get(0), soon = bookings.get(1);
        assertThat(later.get("offerTitle").asString()).isEqualTo("Atelier pitch");
        assertThat(later.get("coachSlug").asString()).isEqualTo(slug);
        assertThat(later.get("cancellable").asBoolean()).isTrue();
        assertThat(soon.get("cancellable").asBoolean()).isFalse();

        // Une autre personne ne voit ni n'annule ces réservations
        Account omar = signup("Omar", "ACCOUNT");
        assertThat(json(perform(get("/api/v1/me/bookings"), omar.accessToken(), null, 200)).get("items")).isEmpty();
        perform(post("/api/v1/me/bookings/" + later.get("id").asString() + "/cancel"), omar.accessToken(), null, 404);

        // Annuler : à moins de 24 h, refusé ; sinon la place se libère et le coach est prévenu
        assertThat(json(perform(post("/api/v1/me/bookings/" + soon.get("id").asString() + "/cancel"), fatou.accessToken(), null, 409))
                .get("code").asString()).isEqualTo("TOO_LATE");
        int coachMails = mailer.to(coach.email()).size();
        perform(post("/api/v1/me/bookings/" + later.get("id").asString() + "/cancel"), fatou.accessToken(), null, 204);
        assertThat(mailer.to(coach.email())).hasSize(coachMails + 1);
        assertThat(json(perform(get("/api/v1/me/bookings"), fatou.accessToken(), null, 200)).get("items").get(0)
                .get("status").asString()).isEqualTo("CANCELLED");

        // Fiche projet : vide au départ, puis remplie ; codes vérifiés
        JsonNode empty = json(perform(get("/api/v1/me/client-profile"), fatou.accessToken(), null, 200));
        assertThat(empty.get("onboarded").asBoolean()).isFalse();
        perform(put("/api/v1/me/client-profile"), fatou.accessToken(), "{\"sector\":\"SPACE\"}", 422);
        perform(put("/api/v1/me/client-profile"), fatou.accessToken(),
                "{\"needs\":[\"FINANCE\",\"MARKETING\",\"SALES\",\"LEGAL\"]}", 422);
        JsonNode saved = json(perform(put("/api/v1/me/client-profile"), fatou.accessToken(), """
                {"projectName":"Jus de bissap","sector":"FOOD","stage":"IDEA","needs":["FINANCE","MARKETING"],"city":"Thiès","countryCode":"sn"}
                """, 200));
        assertThat(saved.get("onboarded").asBoolean()).isTrue();
        assertThat(saved.get("countryCode").asString()).isEqualTo("SN");
        assertThat(saved.get("needs")).hasSize(2);

        // Le coach voit la fiche de la personne qui lui écrit
        perform(post("/api/v1/coach-conversations"), fatou.accessToken(), "{\"coachSlug\":\"" + slug + "\",\"body\":\"Bonjour\"}", 201);
        JsonNode project = json(perform(get(org(coach, "/inquiries")), coach.accessToken(), null, 200)).get("items").get(0).get("project");
        assertThat(project.get("projectName").asString()).isEqualTo("Jus de bissap");
        assertThat(project.get("sector").asString()).isEqualTo("FOOD");

        // Favoris : ajout idempotent, coach inconnu refusé, retrait
        perform(put("/api/v1/me/favorite-coaches/" + slug), fatou.accessToken(), null, 204);
        perform(put("/api/v1/me/favorite-coaches/" + slug), fatou.accessToken(), null, 204);
        perform(put("/api/v1/me/favorite-coaches/personne-inconnue"), fatou.accessToken(), null, 404);
        JsonNode favorites = json(perform(get("/api/v1/me/favorite-coaches"), fatou.accessToken(), null, 200)).get("items");
        assertThat(favorites).hasSize(1);
        assertThat(favorites.get(0).asString()).isEqualTo(slug);
        perform(delete("/api/v1/me/favorite-coaches/" + slug), fatou.accessToken(), null, 204);
        assertThat(json(perform(get("/api/v1/me/favorite-coaches"), fatou.accessToken(), null, 200)).get("items")).isEmpty();
    }
}
