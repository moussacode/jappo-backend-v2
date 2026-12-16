package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Échanges avec un coach : compte requis, demandes du coach, emails sans le contenu (docs/api.md, § 8.21). */
class CoachInquiryFlowTest extends IntegrationTest {

    private Account signup(String first, String kind) throws Exception {
        String email = uniqueEmail(first.toLowerCase());
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"%s","lastName":"Sow","email":"%s","password":"%s","kind":"%s"}
                """.formatted(first, email, PASSWORD, kind), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account account = login(email, PASSWORD);
        JsonNode memberships = json(perform(get("/api/v1/me"), account.accessToken(), null, 200)).get("memberships");
        UUID orgId = memberships.isEmpty() ? null : UUID.fromString(memberships.get(0).get("organizationId").asString());
        return new Account(email, account.accessToken(), account.refreshCookie(), orgId, null);
    }

    @Test
    void une_personne_inscrite_ecrit_au_coach_qui_repond_dans_son_espace() throws Exception {
        Account coach = signup("Mariama", "COACH");
        String slug = "mariama-" + System.nanoTime() % 100000;
        perform(put(org(coach, "/coach-profile")), coach.accessToken(), """
                {"slug":"%s","headline":"Coach finance","bio":"","city":"Thiès","countryCode":"sn","specialities":["FINANCE"],
                 "languages":["fr"],"online":true,"onsite":false,"whatsapp":"","linkedinUrl":"","published":true}
                """.formatted(slug), 200);

        // Un compte sans espace : l'entrepreneur
        Account fatou = signup("Fatou", "ACCOUNT");
        assertThat(fatou.organizationId()).isNull();

        // Sans compte, on ne peut pas écrire
        perform(post("/api/v1/coach-conversations"), null, "{\"coachSlug\":\"" + slug + "\",\"body\":\"Bonjour\"}", 401);

        String id = json(perform(post("/api/v1/coach-conversations"), fatou.accessToken(),
                "{\"coachSlug\":\"" + slug + "\",\"body\":\"Bonjour, je lance une marque de jus.\"}", 201)).get("id").asString();
        var toCoach = mailer.to(coach.email()).getLast();
        assertThat(toCoach.subject()).isEqualTo("Nouvelle demande de Fatou Sow");
        assertThat(toCoach.body()).contains("/demandes?conversation=" + id).doesNotContain("marque de jus");

        // Deuxième message avant que le coach ait lu : pas de second email
        int coachMails = mailer.to(coach.email()).size();
        String again = json(perform(post("/api/v1/coach-conversations"), fatou.accessToken(),
                "{\"coachSlug\":\"" + slug + "\",\"body\":\"Vous êtes disponible en janvier ?\"}", 201)).get("id").asString();
        assertThat(again).isEqualTo(id);
        assertThat(mailer.to(coach.email())).hasSize(coachMails);

        assertThat(json(perform(get(org(coach, "/inquiries/unread")), coach.accessToken(), null, 200)).get("count").asInt()).isEqualTo(1);
        JsonNode list = json(perform(get(org(coach, "/inquiries")), coach.accessToken(), null, 200)).get("items");
        assertThat(list.get(0).get("email").asString()).isEqualTo(fatou.email());
        JsonNode thread = json(perform(get(org(coach, "/inquiries/" + id)), coach.accessToken(), null, 200));
        assertThat(thread.get("messages")).hasSize(2);
        assertThat(json(perform(get(org(coach, "/inquiries/unread")), coach.accessToken(), null, 200)).get("count").asInt()).isZero();

        // Le coach répond : la personne est prévenue, sans le contenu
        perform(post(org(coach, "/inquiries/" + id + "/messages")), coach.accessToken(), "{\"body\":\"Oui, mardi à 10 h ?\"}", 204);
        var toClient = mailer.to(fatou.email()).getLast();
        assertThat(toClient.subject()).isEqualTo("Mariama Sow vous a répondu");
        assertThat(toClient.body()).contains("/echanges?conversation=" + id).doesNotContain("mardi");

        JsonNode mine = json(perform(get("/api/v1/coach-conversations"), fatou.accessToken(), null, 200)).get("items");
        assertThat(mine.get(0).get("unread").asBoolean()).isTrue();
        assertThat(mine.get(0).get("coachSlug").asString()).isEqualTo(slug);
        JsonNode clientThread = json(perform(get("/api/v1/coach-conversations/" + id), fatou.accessToken(), null, 200));
        assertThat(clientThread.get("messages")).hasSize(3);
        assertThat(clientThread.get("messages").get(2).get("author").asString()).isEqualTo("COACH");
        assertThat(json(perform(get("/api/v1/coach-conversations"), fatou.accessToken(), null, 200)).get("items").get(0)
                .get("unread").asBoolean()).isFalse();

        // Écrits hors ligne puis renvoyés avec la même clé : enregistrés une seule fois, de chaque côté
        for (int i = 0; i < 2; i++) {
            perform(post("/api/v1/coach-conversations/" + id + "/messages").header("Idempotency-Key", "hors-ligne-client"),
                    fatou.accessToken(), "{\"body\":\"Mardi me va.\"}", 204);
            perform(post(org(coach, "/inquiries/" + id + "/messages")).header("Idempotency-Key", "hors-ligne-coach"),
                    coach.accessToken(), "{\"body\":\"Parfait, à mardi.\"}", 204);
        }
        assertThat(json(perform(get("/api/v1/coach-conversations/" + id), fatou.accessToken(), null, 200)).get("messages")).hasSize(5);

        // Une autre personne ne voit pas cet échange ; le coach ne s'écrit pas à lui-même
        Account other = signup("Omar", "ACCOUNT");
        perform(get("/api/v1/coach-conversations/" + id), other.accessToken(), null, 404);
        assertThat(json(perform(post("/api/v1/coach-conversations"), coach.accessToken(),
                "{\"coachSlug\":\"" + slug + "\",\"body\":\"Test\"}", 409)).get("code").asString()).isEqualTo("OWN_SPACE");

        // Bloquée : la personne ne peut plus écrire
        perform(put(org(coach, "/inquiries/" + id + "/blocked")), coach.accessToken(), "{\"blocked\":true}", 204);
        perform(post("/api/v1/coach-conversations/" + id + "/messages"), fatou.accessToken(), "{\"body\":\"Allô ?\"}", 403);
    }
}
