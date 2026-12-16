package sn.jappo.chat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Messagerie : canaux de cohorte et de projet, canaux thématiques, conversations privées, non lus, fichiers. */
class ChatFlowTest extends IntegrationTest {

    private Account admin;
    private Account coach;
    private Account otherCoach;
    private Account fatou;
    private Account awa;
    private Account moussa;
    private String cohortA;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Messagerie");
        coach = invite(admin, "FACILITATOR");
        otherCoach = invite(admin, "FACILITATOR");
        String program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201);
        cohortA = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today(), today().plusDays(60), coach.memberId()), 201));
        String cohortB = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today(), today().plusDays(60), otherCoach.memberId()), 201));
        fatou = joinCohort(cohortA, "AgriFresh", "Fatou");
        awa = joinCohort(cohortA, "Kaay", "Awa");
        moussa = joinCohort(cohortB, "Sama", "Moussa");
    }

    @Test
    void canaux_messages_non_lus_et_droits() throws Exception {
        // Fatou : le canal de sa cohorte et celui de son projet, créés tout seuls
        JsonNode mine = get(fatou, "/channels", 200);
        assertThat(titles(mine)).containsExactlyInAnyOrder("Cohorte A", "AgriFresh");
        String cohortChannel = channel(mine, "COHORT");
        String projectChannel = channel(mine, "PROJECT");

        // Elle écrit à la cohorte : Awa et le coach ont un non lu ; Moussa (autre cohorte) n'y a pas accès
        JsonNode hello = post(fatou, "/channels/" + cohortChannel + "/messages", "{\"body\":\"Bonjour à tous !\"}", 201);
        assertThat(hello.get("mine").asBoolean()).isTrue();
        assertThat(unread(get(awa, "/channels", 200), cohortChannel)).isEqualTo(1);
        assertThat(unread(get(coach, "/channels", 200), cohortChannel)).isEqualTo(1);
        assertThat(unread(get(fatou, "/channels", 200), cohortChannel)).isZero();
        get(moussa, "/channels/" + cohortChannel + "/messages", 404);
        // Le canal du projet : ses porteurs et ses coachs seulement
        get(awa, "/channels/" + projectChannel + "/messages", 404);
        post(coach, "/channels/" + projectChannel + "/messages", "{\"body\":\"Où en sont vos entretiens ?\"}", 201);

        // Étape 50 : un message écrit hors ligne repart avec sa clé ; deux envois, un seul message
        String path = org(coach, "/channels/" + projectChannel + "/messages");
        JsonNode first = read(perform(postRequest(path).header("Idempotency-Key", "hors-ligne-1"), coach.accessToken(), "{\"body\":\"Écrit dans le bus\"}", 201));
        JsonNode again = read(perform(postRequest(path).header("Idempotency-Key", "hors-ligne-1"), coach.accessToken(), "{\"body\":\"Écrit dans le bus\"}", 201));
        assertThat(again.get("id").asString()).isEqualTo(first.get("id").asString());
        assertThat(get(coach, "/channels/" + projectChannel + "/messages", 200).get("items").size()).isEqualTo(2);

        JsonNode page = get(awa, "/channels/" + cohortChannel + "/messages", 200);
        assertThat(page.get("items").get(0).get("body").asString()).isEqualTo("Bonjour à tous !");
        assertThat(page.get("items").get(0).get("author").get("firstName").asString()).isEqualTo("Fatou");
        post(awa, "/channels/" + cohortChannel + "/read", null, 204);
        assertThat(unread(get(awa, "/channels", 200), cohortChannel)).isZero();

        // Modifier : l'auteur seulement ; supprimer : l'auteur ou l'admin, le message reste vidé
        String helloId = hello.get("id").asString();
        patch(awa, "/messages/" + helloId, "{\"body\":\"x\"}", 403);
        JsonNode edited = patch(fatou, "/messages/" + helloId, "{\"body\":\"Bonjour la cohorte !\"}", 200);
        assertThat(edited.get("editedAt").isNull()).isFalse();
        delete(admin, "/messages/" + helloId, 204);
        JsonNode after = get(fatou, "/channels/" + cohortChannel + "/messages", 200).get("items").get(0);
        assertThat(after.get("deleted").asBoolean()).isTrue();
        assertThat(after.get("body").isNull()).isTrue();

        // Un fichier partagé : l'audience le télécharge, les autres non ; il apparaît dans « Fichiers »
        String fileId = upload(fatou, "pitch.pdf").get("id").asString();
        JsonNode withFile = post(fatou, "/channels/" + cohortChannel + "/messages", "{\"fileId\":\"%s\"}".formatted(fileId), 201);
        assertThat(withFile.get("file").get("name").asString()).isEqualTo("pitch.pdf");
        perform(getRequest(org(awa, "/messages/" + withFile.get("id").asString() + "/file")), awa.accessToken(), null, 200);
        perform(getRequest(org(moussa, "/messages/" + withFile.get("id").asString() + "/file")), moussa.accessToken(), null, 404);
        assertThat(get(coach, "/channels/" + cohortChannel + "/files", 200).get("items")).hasSize(1);
        post(fatou, "/channels/" + cohortChannel + "/messages", "{\"body\":\"  \"}", 422);

        // Rattrapage : ce qui a changé après un instant
        clock.advance(Duration.ofSeconds(5));
        String since = clock.instant().toString();
        clock.advance(Duration.ofSeconds(5));
        post(awa, "/channels/" + cohortChannel + "/messages", "{\"body\":\"Merci !\"}", 201);
        JsonNode newer = get(fatou, "/channels/" + cohortChannel + "/messages?after=" + since, 200);
        assertThat(newer.get("items")).hasSize(1);
        clock.advance(Duration.ofSeconds(-10));
    }

    @Test
    void canaux_thematiques_et_conversations_privees() throws Exception {
        // Un coach crée un canal pour sa cohorte ; pas pour une autre, ni pour toute la structure
        JsonNode topic = post(coach, "/channels", "{\"name\":\"Financement\",\"cohortId\":\"%s\"}".formatted(cohortA), 201);
        assertThat(topic.get("kind").asString()).isEqualTo("TOPIC");
        post(otherCoach, "/channels", "{\"name\":\"Intrus\",\"cohortId\":\"%s\"}".formatted(cohortA), 404);
        post(coach, "/channels", "{\"name\":\"Partout\"}", 422);
        post(fatou, "/channels", "{\"name\":\"Non\"}", 403);
        assertThat(titles(get(fatou, "/channels", 200))).contains("Financement");
        assertThat(titles(get(moussa, "/channels", 200))).doesNotContain("Financement");
        // L'admin : un canal pour toute la structure
        post(admin, "/channels", "{\"name\":\"Annonces\"}", 201);
        assertThat(titles(get(moussa, "/channels", 200))).contains("Annonces");

        // Conversations privées : avec l'équipe et sa cohorte, pas avec une autre cohorte
        List<String> contacts = new ArrayList<>();
        get(fatou, "/chat/contacts", 200).get("items").forEach(p -> contacts.add(p.get("firstName").asString()));
        assertThat(contacts).contains("Awa").doesNotContain("Moussa", "Fatou");
        JsonNode dm = post(fatou, "/channels/direct", "{\"memberId\":\"%s\"}".formatted(awa.memberId()), 200);
        assertThat(dm.get("title").asString()).isEqualTo("Awa Nom");
        String dmId = dm.get("id").asString();
        assertThat(post(awa, "/channels/direct", "{\"memberId\":\"%s\"}".formatted(fatou.memberId()), 200).get("id").asString()).isEqualTo(dmId);
        post(fatou, "/channels/direct", "{\"memberId\":\"%s\"}".formatted(moussa.memberId()), 404);
        post(fatou, "/channels/" + dmId + "/messages", "{\"body\":\"On se voit demain ?\"}", 201);
        // L'admin ne lit pas les conversations privées des autres
        get(admin, "/channels/" + dmId + "/messages", 404);
        assertThat(unread(get(awa, "/channels", 200), dmId)).isEqualTo(1);
    }

    private static List<String> titles(JsonNode list) {
        List<String> values = new ArrayList<>();
        list.get("items").forEach(i -> values.add(i.get("title").asString()));
        return values;
    }

    private static String channel(JsonNode list, String kind) {
        for (JsonNode c : list.get("items")) if (c.get("kind").asString().equals(kind)) return c.get("id").asString();
        throw new AssertionError("pas de canal " + kind);
    }

    private static long unread(JsonNode list, String channelId) {
        for (JsonNode c : list.get("items")) if (c.get("id").asString().equals(channelId)) return c.get("unread").asLong();
        throw new AssertionError("canal absent");
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private JsonNode upload(Account who, String name) throws Exception {
        byte[] pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        var request = multipart(org(who, "/files")).file(new MockMultipartFile("file", name, "application/pdf", pdf))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return json(result);
    }

    private Account joinCohort(String cohortId, String projectName, String firstName) throws Exception {
        String email = uniqueEmail("porteur");
        post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"Nom\",\"password\":\"%s\"}".formatted(firstName, PASSWORD), 200));
        return new Account(email, accepted.get("accessToken").asString(), null,
                UUID.fromString(accepted.get("organizationId").asString()), UUID.fromString(accepted.get("memberId").asString()));
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode patch(Account who, String path, String body, int status) throws Exception {
        return read(perform(patchRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode delete(Account who, String path, int status) throws Exception {
        return read(perform(deleteRequest(org(who, path)), who.accessToken(), null, status));
    }

    private JsonNode get(Account who, String path, int status) throws Exception {
        return read(perform(getRequest(org(who, path)), who.accessToken(), null, status));
    }

    private static JsonNode read(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        return body.isEmpty() ? null : JSON.readTree(body);
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }
}
