package sn.jappo.support;

import jakarta.servlet.http.Cookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Base des tests d'intégration : application complète, MySQL réel, MockMvc.
 * Chaque appel vient d'une IP différente (limitation de débit indépendante entre tests).
 */
// Le .env local (identifiants de la base) est importé comme pour l'application, mais jamais son
// profil : une propriété de test l'emporte sur lui.
@SpringBootTest(properties = "SPRING_PROFILES_ACTIVE=")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestConfig.class)
public abstract class IntegrationTest {

    protected static final String PASSWORD = "Mot-de-passe-solide-1";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected TestConfig.RecordingMailer mailer;
    @Autowired
    protected TestConfig.MutableClock clock;

    /** Une personne connectée, avec sa structure active éventuelle. */
    public record Account(String email, String accessToken, Cookie refreshCookie, UUID organizationId, UUID memberId) {
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + SEQUENCE.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 6) + "@jappo.test";
    }

    protected static String ip() {
        int n = SEQUENCE.incrementAndGet();
        return "10." + (n >> 16 & 255) + "." + (n >> 8 & 255) + "." + (n & 255);
    }

    // ------------------------------------------------------------------ parcours complets

    /** Inscription + vérification de l'email + connexion : renvoie l'admin de la nouvelle structure. */
    protected Account signupAdmin(String organizationName) throws Exception {
        String email = uniqueEmail("admin");
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"Awa","lastName":"Diallo","email":"%s","password":"%s","organizationName":"%s"}
                """.formatted(email, PASSWORD, organizationName), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account account = login(email, PASSWORD);
        JsonNode me = json(perform(get("/api/v1/me"), account.accessToken(), null, 200));
        JsonNode membership = me.get("memberships").get(0);
        return new Account(email, account.accessToken(), account.refreshCookie(),
                UUID.fromString(membership.get("organizationId").asString()),
                UUID.fromString(membership.get("memberId").asString()));
    }

    /** Invite une personne dans la structure de l'admin et lui fait accepter (création de compte). */
    protected Account invite(Account admin, String role) throws Exception {
        String email = uniqueEmail(role.toLowerCase());
        JsonNode result = json(perform(post(org(admin, "/invitations")), admin.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"%s\"}]}".formatted(email, role), 201));
        if (!result.get("items").get(0).get("errorCode").isNull()) throw new AssertionError(result.toString());
        String token = mailer.lastToken(email, "/invitation/");
        MvcResult accepted = perform(post("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Prénom\",\"lastName\":\"Nom\",\"password\":\"%s\"}".formatted(PASSWORD), 200);
        JsonNode body = json(accepted);
        return new Account(email, body.get("accessToken").asString(), accepted.getResponse().getCookie("jappo_refresh"),
                UUID.fromString(body.get("organizationId").asString()), UUID.fromString(body.get("memberId").asString()));
    }

    /** Compte créé dans une réservation (étape 52) : session ouverte tout de suite, adresse pas encore vérifiée. */
    protected Account quickAccount(String email) throws Exception {
        MvcResult result = perform(post("/api/v1/auth/quick-signup"), null, """
                {"firstName":"Fatou","lastName":"Sow","email":"%s","password":"%s"}
                """.formatted(email, PASSWORD), 200);
        return new Account(email, json(result).get("accessToken").asString(),
                result.getResponse().getCookie("jappo_refresh"), null, null);
    }

    protected Account login(String email, String password) throws Exception {
        MvcResult result = perform(post("/api/v1/auth/login"), null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password), 200);
        return new Account(email, json(result).get("accessToken").asString(),
                result.getResponse().getCookie("jappo_refresh"), null, null);
    }

    // ------------------------------------------------------------------ requêtes

    protected static String org(Account account, String path) {
        return "/api/v1/orgs/" + account.organizationId() + path;
    }

    /** Exécute une requête et vérifie le statut attendu. */
    protected MvcResult perform(MockHttpServletRequestBuilder request, String accessToken, String body, int expectedStatus)
            throws Exception {
        String remote = ip();
        request.with(r -> { r.setRemoteAddr(remote); return r; });
        if (accessToken != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        MvcResult result = mvc.perform(request).andReturn();
        int status = result.getResponse().getStatus();
        if (status != expectedStatus) {
            throw new AssertionError("Statut " + status + " au lieu de " + expectedStatus + " pour "
                    + result.getRequest().getMethod() + " " + result.getRequest().getRequestURI() + " : "
                    + result.getResponse().getContentAsString());
        }
        return result;
    }

    protected int status(MockHttpServletRequestBuilder request, String accessToken, String body) throws Exception {
        String remote = ip();
        request.with(r -> { r.setRemoteAddr(remote); return r; });
        if (accessToken != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    protected static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    protected static MockHttpServletRequestBuilder getRequest(String url) {
        return get(url);
    }

    protected static MockHttpServletRequestBuilder postRequest(String url) {
        return post(url);
    }

    protected static MockHttpServletRequestBuilder patchRequest(String url) {
        return patch(url);
    }

    protected static MockHttpServletRequestBuilder putRequest(String url) {
        return put(url);
    }

    protected static MockHttpServletRequestBuilder deleteRequest(String url) {
        return delete(url);
    }
}
