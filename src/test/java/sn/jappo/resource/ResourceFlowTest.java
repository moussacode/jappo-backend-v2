package sn.jappo.resource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Bibliothèque de ressources : ajouter, joindre aux activités, copie au lancement, accès de l'entrepreneur (docs/api.md, § 8.7). */
class ResourceFlowTest extends IntegrationTest {

    private static final byte[] PDF = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n"
            .getBytes(StandardCharsets.US_ASCII);

    private Account admin;
    private Account coach;
    private String program;
    private String activity;

    @BeforeEach
    void programme() throws Exception {
        admin = signupAdmin("Ressources");
        coach = invite(admin, "FACILITATOR");
        program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        activity = id(post(admin, "/steps/" + step + "/activities", "{\"title\":\"Business Model Canvas\",\"kind\":\"TASK\"}", 201));
    }

    @Test
    void bibliotheque_jointe_aux_activites_et_vue_par_l_entrepreneur() throws Exception {
        // Un lien (le schéma est ajouté), un fichier (titre par défaut : le nom du fichier)
        JsonNode link = post(coach, "/resources", "{\"title\":\"Guide du BMC\",\"url\":\"strategyzer.com/canvas\"}", 201);
        assertThat(link.get("url").asString()).isEqualTo("https://strategyzer.com/canvas");
        assertThat(link.get("kind").asString()).isEqualTo("LINK");
        String fileId = upload(coach, "modele-bmc.pdf").get("id").asString();
        JsonNode file = post(coach, "/resources", "{\"fileId\":\"%s\",\"description\":\"À imprimer\"}".formatted(fileId), 201);
        assertThat(file.get("title").asString()).isEqualTo("modele-bmc");
        assertThat(file.get("fileName").asString()).isEqualTo("modele-bmc.pdf");
        // Jamais javascript:, data: ni un fichier téléversé par quelqu'un d'autre
        post(coach, "/resources", "{\"url\":\"javascript:alert(1)\"}", 422);
        post(admin, "/resources", "{\"fileId\":\"%s\"}".formatted(fileId), 422);
        post(coach, "/resources", "{\"title\":\"Rien\"}", 422);

        JsonNode library = get(admin, "/resources?q=bmc", 200);
        assertThat(titles(library)).containsExactlyInAnyOrder("Guide du BMC", "modele-bmc");
        assertThat(titles(get(admin, "/resources?kind=LINK", 200))).containsExactly("Guide du BMC");

        // Joindre à l'activité du programme
        JsonNode updated = patch(admin, "/activities/" + activity, """
                {"title":"Business Model Canvas","kind":"TASK","resourceIds":["%s","%s"]}
                """.formatted(id(link), id(file)), 200);
        assertThat(titles(updated.get("resources"))).containsExactly("Guide du BMC", "modele-bmc");
        assertThat(get(admin, "/resources?q=guide", 200).get("items").get(0).get("usage").asInt()).isEqualTo(1);
        // Sans resourceIds : inchangées
        patch(admin, "/activities/" + activity, "{\"title\":\"BMC\",\"kind\":\"TASK\"}", 200);
        JsonNode content = get(admin, "/programs/" + program + "/content", 200);
        assertThat(content.get("items").get(0).get("activities").get(0).get("resources")).hasSize(2);

        // Lancer une cohorte : les ressources sont copiées
        String cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today(), today().plusDays(60), coach.memberId()), 201));
        JsonNode cohortActivity = get(coach, "/cohorts/" + cohort + "/content", 200).get("items").get(0).get("activities").get(0);
        assertThat(cohortActivity.get("resources")).hasSize(2);

        // L'entrepreneuse les voit dans Mon parcours et télécharge le fichier ; une autre, non
        Account fatou = joinCohort(cohort, "AgriFresh");
        JsonNode mine = get(fatou, "/my-journey", 200).get("items").get(0).get("steps").get(0).get("activities").get(0);
        assertThat(titles(mine.get("resources"))).containsExactly("Guide du BMC", "modele-bmc");
        MvcResult download = perform(getRequest(org(fatou, "/resources/" + id(file) + "/file")), fatou.accessToken(), null, 200);
        assertThat(download.getResponse().getHeader("Content-Disposition")).contains("modele-bmc.pdf");
        assertThat(download.getResponse().getContentAsByteArray()).isEqualTo(PDF);
        get(fatou, "/resources", 403);
        Account other = invite(admin, "PARTICIPANT");
        get(other, "/resources/" + id(file) + "/file", 404);

        // Le coach ajuste les ressources d'une activité de sa cohorte, sans toucher au programme
        JsonNode adjusted = put(coach, "/cohort-activities/" + id(cohortActivity) + "/resources",
                "{\"resourceIds\":[\"%s\"]}".formatted(id(link)), 200);
        assertThat(titles(adjusted.get("resources"))).containsExactly("Guide du BMC");
        assertThat(get(admin, "/programs/" + program + "/content", 200).get("items").get(0).get("activities").get(0).get("resources")).hasSize(2);
        get(fatou, "/resources/" + id(file) + "/file", 404);

        // Une ressource jointe ne se supprime pas : on l'archive ; archivée, on ne la joint plus ailleurs
        JsonNode refused = delete(admin, "/resources/" + id(file), 409);
        assertThat(refused.get("code").asString()).isEqualTo("HAS_HISTORY");
        post(admin, "/resources/" + id(file) + "/archive", null, 200);
        assertThat(titles(get(admin, "/resources", 200))).containsExactly("Guide du BMC");
        assertThat(titles(get(admin, "/resources?archived=true", 200))).containsExactly("modele-bmc");
        String step2 = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Marché\"}", 201));
        post(admin, "/steps/" + step2 + "/activities", """
                {"title":"Étude","kind":"TASK","resourceIds":["%s"]}
                """.formatted(id(file)), 422);
        // Déjà jointe : elle reste permise sur l'activité qui l'a
        patch(admin, "/activities/" + activity, """
                {"title":"BMC","kind":"TASK","resourceIds":["%s","%s"]}
                """.formatted(id(link), id(file)), 200);

        // Recherche ⌘K
        assertThat(titles(get(admin, "/search?q=guide", 200).get("resources"))).containsExactly("Guide du BMC");

        // Jamais jointe : supprimée
        String unused = id(post(admin, "/resources", "{\"title\":\"Brouillon\",\"url\":\"https://exemple.sn\"}", 201));
        delete(admin, "/resources/" + unused, 204);
        get(admin, "/resources/" + unused, 404);
    }

    @Test
    void ressources_de_l_entrepreneur_recues_et_personnelles() throws Exception {
        JsonNode guide = post(coach, "/resources", "{\"title\":\"Guide du BMC\",\"url\":\"https://strategyzer.com\"}", 201);
        patch(admin, "/activities/" + activity, "{\"title\":\"BMC\",\"kind\":\"TASK\",\"resourceIds\":[\"%s\"]}".formatted(id(guide)), 200);
        String cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today(), today().plusDays(60), coach.memberId()), 201));
        Account fatou = joinCohort(cohort, "AgriFresh");
        Account awa = joinCohort(cohort, "Kaay");

        // Reçues : avec l'étape et l'activité qui les portent
        JsonNode mine = get(fatou, "/my-resources", 200);
        assertThat(mine.get("projects").get(0).get("name").asString()).isEqualTo("AgriFresh");
        JsonNode received = mine.get("received").get(0);
        assertThat(received.get("resource").get("title").asString()).isEqualTo("Guide du BMC");
        assertThat(received.get("stepTitle").asString()).isEqualTo("Idée");
        assertThat(received.get("activityTitle").asString()).isEqualTo("BMC");

        // Les siennes : privées, puis partagées avec son projet
        String fileId = upload(fatou, "interviews.pdf").get("id").asString();
        JsonNode note = post(fatou, "/my-resources", "{\"fileId\":\"%s\"}".formatted(fileId), 201);
        assertThat(note.get("mine").asBoolean()).isTrue();
        assertThat(note.get("sharedWith").isNull()).isTrue();
        String noteId = note.get("resource").get("id").asString();
        String projectId = mine.get("projects").get(0).get("id").asString();
        JsonNode shared = patch(fatou, "/my-resources/" + noteId,
                "{\"title\":\"Entretiens\",\"projectId\":\"%s\"}".formatted(projectId), 200);
        assertThat(shared.get("sharedWith").get("name").asString()).isEqualTo("AgriFresh");
        perform(getRequest(org(fatou, "/resources/" + noteId + "/file")), fatou.accessToken(), null, 200);

        // Personne d'autre : ni Awa (autre projet), ni la bibliothèque de l'équipe, ni une activité
        String awaProject = get(awa, "/my-resources", 200).get("projects").get(0).get("id").asString();
        patch(fatou, "/my-resources/" + noteId, "{\"title\":\"x\",\"projectId\":\"%s\"}".formatted(awaProject), 422);
        assertThat(get(awa, "/my-resources", 200).get("personal")).isEmpty();
        get(awa, "/resources/" + noteId + "/file", 404);
        patch(awa, "/my-resources/" + noteId, "{\"title\":\"x\"}", 404);
        assertThat(titles(get(admin, "/resources", 200))).doesNotContain("Entretiens");
        get(admin, "/resources/" + noteId, 404);
        patch(admin, "/activities/" + activity, "{\"title\":\"BMC\",\"kind\":\"TASK\",\"resourceIds\":[\"%s\"]}".formatted(noteId), 422);

        delete(fatou, "/my-resources/" + noteId, 204);
        assertThat(get(fatou, "/my-resources", 200).get("personal")).isEmpty();
    }

    private static List<String> titles(JsonNode node) {
        JsonNode list = node.has("items") ? node.get("items") : node;
        List<String> values = new ArrayList<>();
        list.forEach(i -> values.add(i.get("title").asString()));
        return values;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private JsonNode upload(Account who, String name) throws Exception {
        var request = multipart(org(who, "/files")).file(new MockMultipartFile("file", name, "application/pdf", PDF))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + who.accessToken());
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(201);
        return json(result);
    }

    private Account joinCohort(String cohortId, String projectName) throws Exception {
        String email = uniqueEmail("porteur");
        post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(PASSWORD), 200));
        return new Account(email, accepted.get("accessToken").asString(), null,
                java.util.UUID.fromString(accepted.get("organizationId").asString()),
                java.util.UUID.fromString(accepted.get("memberId").asString()));
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode patch(Account who, String path, String body, int status) throws Exception {
        return read(perform(patchRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode put(Account who, String path, String body, int status) throws Exception {
        return read(perform(putRequest(org(who, path)), who.accessToken(), body, status));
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
