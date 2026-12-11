package sn.jappo.helpdesk;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.jappo.auth.app.SuperAdminProperties;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Support : demande, fil, notes internes, droits (docs/api.md, § 8.12). */
class HelpdeskFlowTest extends IntegrationTest {

    @Autowired
    private SuperAdminProperties superAdmin;

    private Account root;
    private Account admin;
    private Account entrepreneur;

    @BeforeEach
    void setUp() throws Exception {
        root = login(superAdmin.email(), superAdmin.password());
        admin = signupAdmin("Kër Aide");
        entrepreneur = invite(admin, "PARTICIPANT");
    }

    @Test
    void une_demande_de_bout_en_bout() throws Exception {
        String body = "{\"category\":\"BUG\",\"subject\":\"Je ne peux pas rendre mon livrable\",\"description\":\"Le bouton tourne sans fin.\","
                + "\"organizationId\":\"" + admin.organizationId() + "\",\"pageUrl\":\"/s/ker/parcours\"}";
        String id = json(perform(post("/api/v1/support/requests"), entrepreneur.accessToken(), body, 201)).get("id").asString();

        // L'équipe est prévenue par email
        assertThat(mailer.to(superAdmin.email()).getLast().subject()).contains("Je ne peux pas rendre");

        // La personne voit sa demande ; l'admin de sa structure ne la voit pas
        JsonNode mine = json(perform(get("/api/v1/support/requests"), entrepreneur.accessToken(), null, 200));
        assertThat(mine.get("items")).hasSize(1);
        assertThat(json(perform(get("/api/v1/support/requests"), admin.accessToken(), null, 200)).get("items")).isEmpty();
        perform(get("/api/v1/support/requests/" + id), admin.accessToken(), null, 404);
        perform(get("/api/v1/admin/support"), admin.accessToken(), null, 403);

        // L'équipe : une note interne, puis une réponse
        perform(post("/api/v1/admin/support/" + id + "/messages"), root.accessToken(), "{\"body\":\"Bug connu ?\",\"internal\":true}", 204);
        perform(post("/api/v1/admin/support/" + id + "/messages"), root.accessToken(), "{\"body\":\"Videz le cache et réessayez.\",\"internal\":false}", 204);
        assertThat(mailer.to(entrepreneur.email()).getLast().body()).contains("Videz le cache");

        JsonNode staffView = json(perform(get("/api/v1/admin/support/" + id), root.accessToken(), null, 200));
        assertThat(staffView.get("messages")).hasSize(3);
        assertThat(staffView.get("request").get("status").asString()).isEqualTo("WAITING");
        assertThat(staffView.get("request").get("organizationName").asString()).isEqualTo("Kër Aide");

        // La personne ne voit pas la note interne
        JsonNode thread = json(perform(get("/api/v1/support/requests/" + id), entrepreneur.accessToken(), null, 200));
        assertThat(thread.get("messages")).hasSize(2);
        assertThat(thread.toString()).doesNotContain("Bug connu");

        // Elle répond : la demande revient à l'équipe ; puis elle la dit réglée
        perform(post("/api/v1/support/requests/" + id + "/messages"), entrepreneur.accessToken(), "{\"body\":\"Ça marche, merci !\"}", 204);
        assertThat(json(perform(get("/api/v1/admin/support/" + id), root.accessToken(), null, 200)).get("request").get("status").asString())
                .isEqualTo("IN_PROGRESS");
        perform(post("/api/v1/support/requests/" + id + "/resolve"), entrepreneur.accessToken(), null, 204);
        JsonNode open = json(perform(get("/api/v1/admin/support"), root.accessToken(), null, 200));
        for (JsonNode item : open.get("items")) assertThat(item.get("id").asString()).isNotEqualTo(id);
        assertThat(json(perform(get("/api/v1/admin/support?status=RESOLVED"), root.accessToken(), null, 200)).toString()).contains(id);
    }

    @Test
    void attribution_et_etat() throws Exception {
        String id = json(perform(post("/api/v1/support/requests"), admin.accessToken(),
                "{\"category\":\"QUESTION\",\"subject\":\"Comment exporter ?\",\"description\":\"Où est l’export ?\"}", 201)).get("id").asString();
        String me = json(perform(get("/api/v1/me"), root.accessToken(), null, 200)).get("id").asString();

        perform(put("/api/v1/admin/support/" + id + "/assignee"), root.accessToken(), "{\"assigneeId\":\"" + admin.memberId() + "\"}", 422);
        perform(put("/api/v1/admin/support/" + id + "/assignee"), root.accessToken(), "{\"assigneeId\":\"" + me + "\"}", 204);
        JsonNode mine = json(perform(get("/api/v1/admin/support?mine=true"), root.accessToken(), null, 200));
        assertThat(mine.toString()).contains(id).contains("IN_PROGRESS");

        perform(put("/api/v1/admin/support/" + id + "/status"), root.accessToken(), "{\"status\":\"RESOLVED\"}", 204);
        assertThat(json(perform(get("/api/v1/admin/support/" + id), root.accessToken(), null, 200)).get("request").get("status").asString())
                .isEqualTo("RESOLVED");
    }

    @Test
    void sans_compte_depuis_la_page_de_connexion() throws Exception {
        String email = uniqueEmail("visiteur");
        perform(post("/api/v1/support/contact"), null, "{\"name\":\"Awa Ndiaye\",\"email\":\"" + email
                + "\",\"category\":\"ACCOUNT\",\"subject\":\"Je n’arrive pas à me connecter\",\"description\":\"Mot de passe refusé.\",\"locale\":\"fr\"}", 201);
        assertThat(mailer.to(email).getLast().subject()).contains("Je n’arrive pas");
        perform(post("/api/v1/support/contact"), null, "{\"name\":\"X\",\"email\":\"pas-un-email\",\"category\":\"OTHER\",\"subject\":\"s\",\"description\":\"d\"}", 422);
        perform(post("/api/v1/support/requests"), null, "{\"category\":\"OTHER\",\"subject\":\"s\",\"description\":\"d\"}", 401);

        JsonNode queue = json(perform(get("/api/v1/admin/support?q=" + email), root.accessToken(), null, 200));
        assertThat(queue.get("items")).hasSize(1);
        assertThat(queue.get("items").get(0).get("guest").asBoolean()).isTrue();
    }
}
