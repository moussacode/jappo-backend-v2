package sn.jappo.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sn.jappo.support.IntegrationTest;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Audit de sécurité : on fait le tour de toutes les routes du serveur, sans les nommer une à une.
 * Une route ajoutée demain est contrôlée d'office. Trois règles :
 * sans jeton, une route privée répond 401 ; un admin de A sur une route de B ne reçoit jamais de
 * réponse réussie (ni d'erreur 500) ; un compte ordinaire n'entre pas dans la console de l'équipe.
 */
class RouteSweepSecurityTest extends IntegrationTest {

    /** Routes publiques voulues (SecurityConfig), et la poignée de main WebSocket. */
    private static final List<Pattern> PUBLIC = List.of(
            Pattern.compile("^/api/v1/public/.*"),
            Pattern.compile("^/api/v1/auth/(signup|login|google|refresh|logout|password/forgot|password/reset|email/verify|quick-signup)$"),
            Pattern.compile("^/api/v1/invitations/[^/]+(/accept)?$"),
            Pattern.compile("^/api/v1/meeting-links/[^/]+(/requests(/[^/]+/progress)?)?$"),
            Pattern.compile("^/api/v1/support/contact$"),
            Pattern.compile("^/api/v1/plans$"),
            Pattern.compile("^/api/v1/webhooks/.*"),
            Pattern.compile("^/api/v1/openapi\\.json.*"),
            Pattern.compile("^/(actuator|swagger-ui|v3|error|ws).*"));
    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    record Route(String method, String pattern) {
    }

    private List<Route> routes() {
        List<Route> all = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (methods.isEmpty()) all.add(new Route("GET", pattern));
                for (RequestMethod m : methods) all.add(new Route(m.name(), pattern));
            }
        }
        return all;
    }

    private static String fill(String pattern, String orgId) {
        String withOrg = pattern.replace("{orgId}", orgId);
        return withOrg.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
    }

    private static MockHttpServletRequestBuilder request(Route route, String url) {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.request(route.method(), java.net.URI.create(url))
                .header("X-Forwarded-For", ip());
        if (!SAFE.contains(route.method())) builder.contentType(MediaType.APPLICATION_JSON);
        return builder;
    }

    private static boolean isPublic(String url) {
        return PUBLIC.stream().anyMatch(p -> p.matcher(url).matches());
    }

    @Test
    void sans_jeton_toute_route_privee_repond_401() throws Exception {
        List<String> open = new ArrayList<>();
        int checked = 0;
        for (Route route : routes()) {
            String url = fill(route.pattern(), UUID.randomUUID().toString());
            if (isPublic(url)) continue;
            checked++;
            int status = status(request(route, url), null, SAFE.contains(route.method()) ? null : "{}");
            if (status != 401) open.add(route.method() + " " + route.pattern() + " → " + status);
        }
        assertThat(checked).as("routes privées contrôlées").isGreaterThan(150);
        assertThat(open).as("routes privées qui ne demandent pas de connexion").isEmpty();
    }

    @Test
    void un_admin_de_A_n_obtient_rien_sur_les_routes_de_B() throws Exception {
        Account adminA = signupAdmin("Structure A");
        Account adminB = signupAdmin("Structure B");
        List<String> leaks = new ArrayList<>();
        int checked = 0;
        for (Route route : routes()) {
            if (!route.pattern().contains("{orgId}")) continue;
            checked++;
            String url = fill(route.pattern(), adminB.organizationId().toString());
            int status = status(request(route, url), adminA.accessToken(), SAFE.contains(route.method()) ? null : "{}");
            if (status < 400 || status >= 500) leaks.add(route.method() + " " + route.pattern() + " → " + status);
        }
        assertThat(checked).as("routes d'une structure contrôlées").isGreaterThan(80);
        assertThat(leaks).as("routes de B qui répondent à un admin de A").isEmpty();
    }

    @Test
    void un_compte_ordinaire_n_entre_pas_dans_la_console() throws Exception {
        Account admin = signupAdmin("Structure ordinaire");
        List<String> leaks = new ArrayList<>();
        for (Route route : routes()) {
            if (!route.pattern().startsWith("/api/v1/admin")) continue;
            String url = fill(route.pattern(), UUID.randomUUID().toString());
            int status = status(request(route, url), admin.accessToken(), SAFE.contains(route.method()) ? null : "{}");
            if (status != 403) leaks.add(route.method() + " " + route.pattern() + " → " + status);
        }
        assertThat(leaks).as("routes de la console ouvertes à un compte ordinaire").isEmpty();
    }
}
