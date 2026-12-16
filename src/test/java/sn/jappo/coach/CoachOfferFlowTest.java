package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Offres et créneaux d'un coach : brouillon, créneaux, publication, page publique (docs/api.md, § 8.18). */
class CoachOfferFlowTest extends IntegrationTest {

    private Account coach() throws Exception {
        String email = uniqueEmail("coach");
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"Awa","lastName":"Ndiaye","email":"%s","password":"%s","kind":"COACH"}
                """.formatted(email, PASSWORD), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account account = login(email, PASSWORD);
        String orgId = json(perform(get("/api/v1/me"), account.accessToken(), null, 200))
                .get("memberships").get(0).get("organizationId").asString();
        return new Account(email, account.accessToken(), account.refreshCookie(), UUID.fromString(orgId), null);
    }

    private static String offer(String kind, String title, int capacity, boolean online, String location) {
        return """
                {"kind":"%s","title":"%s","summary":"Trois heures pour clarifier votre offre.","description":"",
                 "online":%s,"location":%s,"durationMinutes":180,"priceAmount":15000,"currency":"XOF","capacity":%d}
                """.formatted(kind, title, online, location == null ? "null" : "\"" + location + "\"", capacity);
    }

    @Test
    void le_coach_cree_une_offre_ajoute_des_creneaux_et_la_publie() throws Exception {
        Account coach = coach();
        perform(post(org(coach, "/offers")), coach.accessToken(), offer("WORKSHOP", "Atelier", 12, false, null), 422);
        JsonNode created = json(perform(post(org(coach, "/offers")), coach.accessToken(),
                offer("WORKSHOP", "Atelier pitch à Dakar", 12, false, "Jokkolabs, Dakar"), 201));
        String id = created.get("id").asString();
        String slug = created.get("slug").asString();
        assertThat(slug).startsWith("atelier-pitch-a-dakar");
        assertThat(created.get("status").asString()).isEqualTo("DRAFT");

        Instant in3days = clock.instant().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        Instant in10days = in3days.plus(7, ChronoUnit.DAYS);
        perform(post(org(coach, "/offers/" + id + "/slots")), coach.accessToken(),
                "{\"startsAt\":[\"" + clock.instant().minus(1, ChronoUnit.DAYS) + "\"]}", 422);
        JsonNode withSlots = json(perform(post(org(coach, "/offers/" + id + "/slots")), coach.accessToken(),
                "{\"startsAt\":[\"" + in3days + "\",\"" + in10days + "\",\"" + in3days + "\"]}", 200));
        assertThat(withSlots.get("slots")).hasSize(2);
        assertThat(withSlots.get("slots").get(0).get("endsAt").asString()).isEqualTo(in3days.plus(3, ChronoUnit.HOURS).toString());

        // Brouillon : pas de page publique
        perform(get("/api/v1/public/offers/" + slug), null, null, 404);
        perform(put(org(coach, "/offers/" + id + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);
        JsonNode page = json(perform(get("/api/v1/public/offers/" + slug), null, null, 200));
        assertThat(page.get("slots")).hasSize(2);
        assertThat(page.get("slots").get(0).get("seatsLeft").asInt()).isEqualTo(12);
        assertThat(page.get("coach").get("firstName").asString()).isEqualTo("Awa");
        assertThat(page.get("priceAmount").asInt()).isEqualTo(15000);

        // Moins de places : les créneaux suivent ; retirer un créneau vide le supprime
        String slotId = withSlots.get("slots").get(1).get("id").asString();
        JsonNode smaller = json(perform(put(org(coach, "/offers/" + id)), coach.accessToken(),
                offer("WORKSHOP", "Atelier pitch à Dakar", 8, false, "Jokkolabs, Dakar"), 200));
        assertThat(smaller.get("slots").get(0).get("capacity").asInt()).isEqualTo(8);
        JsonNode after = json(perform(delete(org(coach, "/offers/" + id + "/slots/" + slotId)), coach.accessToken(), null, 200));
        assertThat(after.get("slots")).hasSize(1);

        JsonNode list = json(perform(get(org(coach, "/offers")), coach.accessToken(), null, 200));
        assertThat(list.get("items").get(0).get("upcomingSlots").asInt()).isEqualTo(1);

        // Archivée : la page disparaît
        perform(put(org(coach, "/offers/" + id + "/status")), coach.accessToken(), "{\"status\":\"ARCHIVED\"}", 200);
        perform(get("/api/v1/public/offers/" + slug), null, null, 404);
    }

    /** Une image PNG de 1 × 1 pixel : le type est lu sur le contenu. */
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");

    private String upload(Account who, String name, String type, byte[] content) throws Exception {
        var request = multipart(org(who, "/files")).file(new MockMultipartFile("file", name, type, content))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return json(result).get("id").asString();
    }

    @Test
    void l_offre_et_la_page_du_coach_ont_une_image_de_couverture() throws Exception {
        Account coach = coach();
        JsonNode created = json(perform(post(org(coach, "/offers")), coach.accessToken(),
                offer("WORKSHOP", "Atelier finance", 10, true, null), 201));
        String id = created.get("id").asString();
        String slug = created.get("slug").asString();
        assertThat(created.get("coverKey").isNull()).isTrue();

        // Un PDF n'est pas une image
        String pdf = upload(coach, "plan.pdf", "application/pdf",
                "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII));
        perform(put(org(coach, "/offers/" + id + "/cover")), coach.accessToken(), "{\"fileId\":\"" + pdf + "\"}", 422);

        String png = upload(coach, "couverture.png", "image/png", PNG);
        JsonNode withCover = json(perform(put(org(coach, "/offers/" + id + "/cover")), coach.accessToken(),
                "{\"fileId\":\"" + png + "\"}", 200));
        assertThat(withCover.get("coverKey").asString()).isEqualTo(png.substring(0, 8));
        // Vue du coach même en brouillon ; le public ne la voit qu'une fois l'offre publiée
        assertThat(perform(get(org(coach, "/offers/" + id + "/cover")), coach.accessToken(), null, 200).getResponse()
                .getContentType()).isEqualTo("image/png");
        perform(get("/api/v1/public/offers/" + slug + "/cover"), null, null, 404);
        perform(put(org(coach, "/offers/" + id + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);
        assertThat(json(perform(get("/api/v1/public/offers/" + slug), null, null, 200)).get("coverKey").asString())
                .isEqualTo(png.substring(0, 8));
        perform(get("/api/v1/public/offers/" + slug + "/cover"), null, null, 200);

        JsonNode removed = json(perform(delete(org(coach, "/offers/" + id + "/cover")), coach.accessToken(), null, 200));
        assertThat(removed.get("coverKey").isNull()).isTrue();
        perform(get("/api/v1/public/offers/" + slug + "/cover"), null, null, 404);

        // La page du coach : il faut l'avoir enregistrée
        String cover = upload(coach, "bandeau.png", "image/png", PNG);
        perform(put(org(coach, "/coach-profile/cover")), coach.accessToken(), "{\"fileId\":\"" + cover + "\"}", 409);
        String profileSlug = "awa-finance-" + UUID.randomUUID().toString().substring(0, 6);
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), """
                {"slug":"%s","headline":"Finance pour TPE","bio":null,"city":"Dakar","countryCode":"SN",
                 "specialities":["FINANCE"],"languages":["fr"],"online":true,"onsite":false,"whatsapp":null,
                 "linkedinUrl":null,"published":true}
                """.formatted(profileSlug), 200);
        JsonNode profile = json(perform(put(org(coach, "/coach-profile/cover")), coach.accessToken(),
                "{\"fileId\":\"" + cover + "\"}", 200));
        assertThat(profile.get("coverKey").asString()).isEqualTo(cover.substring(0, 8));
        assertThat(json(perform(get("/api/v1/public/coaches/" + profileSlug), null, null, 200)).get("coverKey").asString())
                .isEqualTo(cover.substring(0, 8));
        perform(get("/api/v1/public/coaches/" + profileSlug + "/cover"), null, null, 200);
    }

    @Test
    void une_seance_individuelle_a_une_seule_place() throws Exception {
        Account coach = coach();
        JsonNode created = json(perform(post(org(coach, "/offers")), coach.accessToken(),
                offer("ONE_TO_ONE", "Diagnostic d'une heure", 10, true, null), 201));
        assertThat(created.get("capacity").asInt()).isEqualTo(1);
    }

    @Test
    void une_structure_classique_n_a_pas_d_offres() throws Exception {
        Account admin = signupAdmin("Kër Incubateur");
        perform(get(org(admin, "/offers")), admin.accessToken(), null, 404);
    }
}
