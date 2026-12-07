package sn.jappo.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.jappo.auth.app.SuperAdminProperties;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Console de la plateforme : droits, structures, comptes, équipe, journal (docs/api.md, § 8.11). */
class PlatformConsoleFlowTest extends IntegrationTest {

    @Autowired
    private SuperAdminProperties superAdmin;

    private Account root;
    private Account admin;
    private Account entrepreneur;

    @BeforeEach
    void setUp() throws Exception {
        root = login(superAdmin.email(), superAdmin.password());
        admin = signupAdmin("Kër Console");
        entrepreneur = invite(admin, "PARTICIPANT");
    }

    @Test
    void reservee_a_l_equipe_de_la_plateforme() throws Exception {
        perform(get("/api/v1/admin/overview"), admin.accessToken(), null, 403);
        perform(get("/api/v1/admin/organizations"), entrepreneur.accessToken(), null, 403);
        perform(get("/api/v1/admin/overview"), null, null, 401);

        JsonNode overview = json(perform(get("/api/v1/admin/overview"), root.accessToken(), null, 200));
        assertThat(overview.get("organizations").asLong()).isPositive();
        assertThat(overview.get("accounts").asLong()).isPositive();
    }

    @Test
    void structures_suspendre_puis_reactiver() throws Exception {
        JsonNode list = json(perform(get("/api/v1/admin/organizations?q=Kër Console"), root.accessToken(), null, 200));
        JsonNode row = null;
        for (JsonNode item : list.get("items")) if (item.get("id").asString().equals(admin.organizationId().toString())) row = item;
        assertThat(row).isNotNull();
        assertThat(row.get("adminEmail").asString()).isEqualTo(admin.email());
        assertThat(row.get("members").asLong()).isEqualTo(2);
        // Les jokers de la recherche ne font pas tout correspondre
        assertThat(json(perform(get("/api/v1/admin/organizations?q=%25"), root.accessToken(), null, 200)).get("items")).isEmpty();

        String id = admin.organizationId().toString();
        JsonNode detail = json(perform(get("/api/v1/admin/organizations/" + id), root.accessToken(), null, 200));
        assertThat(detail.get("members")).hasSize(2);
        assertThat(detail.get("organization").get("name").asString()).isEqualTo("Kër Console");

        perform(post("/api/v1/admin/organizations/" + id + "/suspend"), root.accessToken(), "{\"reason\":\"\"}", 422);
        perform(post("/api/v1/admin/organizations/" + id + "/suspend"), root.accessToken(), "{\"reason\":\"Impayé\"}", 204);
        perform(get(org(admin, "")), admin.accessToken(), null, 403);

        perform(post("/api/v1/admin/organizations/" + id + "/reactivate"), root.accessToken(), "{}", 204);
        perform(get(org(admin, "")), admin.accessToken(), null, 200);

        JsonNode history = json(perform(get("/api/v1/admin/organizations/" + id), root.accessToken(), null, 200)).get("history");
        assertThat(history.get(0).get("action").asString()).isEqualTo("ORGANIZATION_REACTIVATED");
        assertThat(history.get(1).get("detail").asString()).isEqualTo("Impayé");
    }

    @Test
    void comptes_liens_et_blocage() throws Exception {
        UUID userId = accountId(entrepreneur.email());
        JsonNode detail = json(perform(get("/api/v1/admin/accounts/" + userId), root.accessToken(), null, 200));
        assertThat(detail.get("memberships").get(0).get("role").asString()).isEqualTo("PARTICIPANT");

        int before = mailer.to(entrepreneur.email()).size();
        perform(post("/api/v1/admin/accounts/" + userId + "/password-reset"), root.accessToken(), null, 204);
        assertThat(mailer.to(entrepreneur.email())).hasSize(before + 1);
        // Compte déjà vérifié : rien à renvoyer
        perform(post("/api/v1/admin/accounts/" + userId + "/verification"), root.accessToken(), null, 409);

        perform(post("/api/v1/admin/accounts/" + userId + "/block"), root.accessToken(), "{\"reason\":\"Fraude\"}", 204);
        perform(get("/api/v1/me"), entrepreneur.accessToken(), null, 401);
        perform(post("/api/v1/auth/login"), null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(entrepreneur.email(), PASSWORD), 401);
        perform(post("/api/v1/admin/accounts/" + userId + "/password-reset"), root.accessToken(), null, 409);

        perform(post("/api/v1/admin/accounts/" + userId + "/unblock"), root.accessToken(), "{}", 204);
        login(entrepreneur.email(), PASSWORD);
    }

    @Test
    void equipe_support_et_garde_fous() throws Exception {
        UUID adminId = accountId(admin.email());
        UUID rootId = accountId(superAdmin.email());

        perform(put("/api/v1/admin/accounts/" + adminId + "/platform-role"), root.accessToken(), "{\"role\":\"SUPPORT\"}", 204);
        JsonNode me = json(perform(get("/api/v1/me"), admin.accessToken(), null, 200));
        assertThat(me.get("platformRole").asString()).isEqualTo("SUPPORT");
        assertThat(json(perform(get("/api/v1/admin/team"), root.accessToken(), null, 200)).get("items").toString()).contains(admin.email());

        // Le support consulte et envoie des liens, mais ne suspend, ne bloque ni ne change de rôle
        perform(get("/api/v1/admin/overview"), admin.accessToken(), null, 200);
        UUID entrepreneurId = accountId(entrepreneur.email());
        perform(post("/api/v1/admin/accounts/" + entrepreneurId + "/password-reset"), admin.accessToken(), null, 204);
        perform(post("/api/v1/admin/organizations/" + admin.organizationId() + "/suspend"), admin.accessToken(), "{\"reason\":\"x\"}", 403);
        perform(post("/api/v1/admin/accounts/" + entrepreneurId + "/block"), admin.accessToken(), "{\"reason\":\"x\"}", 403);
        perform(put("/api/v1/admin/accounts/" + entrepreneurId + "/platform-role"), admin.accessToken(), "{\"role\":\"SUPPORT\"}", 403);

        // Pas sur soi-même ; un membre de l'équipe n'est pas bloqué sans être retiré de l'équipe
        perform(put("/api/v1/admin/accounts/" + rootId + "/platform-role"), root.accessToken(), "{\"role\":\"USER\"}", 403);
        perform(post("/api/v1/admin/accounts/" + rootId + "/block"), root.accessToken(), "{\"reason\":\"x\"}", 403);
        perform(post("/api/v1/admin/accounts/" + adminId + "/block"), root.accessToken(), "{\"reason\":\"x\"}", 409);

        perform(put("/api/v1/admin/accounts/" + adminId + "/platform-role"), root.accessToken(), "{\"role\":\"USER\"}", 204);
        perform(get("/api/v1/admin/overview"), admin.accessToken(), null, 403);

        JsonNode journal = json(perform(get("/api/v1/admin/audit"), root.accessToken(), null, 200)).get("items");
        assertThat(journal.get(0).get("action").asString()).isEqualTo("ROLE_CHANGED");
        assertThat(journal.get(0).get("detail").asString()).isEqualTo("USER");
    }

    private UUID accountId(String email) throws Exception {
        JsonNode items = json(perform(get("/api/v1/admin/accounts?q=" + email), root.accessToken(), null, 200)).get("items");
        return UUID.fromString(items.get(0).get("id").asString());
    }
}
