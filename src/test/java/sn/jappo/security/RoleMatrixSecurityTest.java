package sn.jappo.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.support.IntegrationTest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Audit de sécurité : à l'intérieur d'une même structure, chaque rôle reste à sa place.
 * Pour chaque route de structure, on lit l'action déclarée par @Authorize ; un membre dont le rôle
 * n'est pas prévu pour cette action reçoit 403, quelle que soit la route. Rien n'est nommé à la
 * main : une route ajoutée demain est contrôlée d'office.
 */
class RoleMatrixSecurityTest extends IntegrationTest {

    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test
    void un_role_non_prevu_recoit_403_sur_chaque_route_de_structure() throws Exception {
        Account admin = signupAdmin("Structure rôles");
        Map<MemberRole, Account> members = Map.of(
                MemberRole.FACILITATOR, invite(admin, "FACILITATOR"),
                MemberRole.PARTICIPANT, invite(admin, "PARTICIPANT"));
        List<String> leaks = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mappings.getHandlerMethods().entrySet()) {
            Authorize authorize = entry.getValue().getMethodAnnotation(Authorize.class);
            if (authorize == null) continue;
            Action action = authorize.value();
            Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
            for (String pattern : entry.getKey().getPatternValues()) {
                if (!pattern.contains("{orgId}")) continue;
                String url = pattern.replace("{orgId}", admin.organizationId().toString())
                        .replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                for (RequestMethod method : methods) {
                    for (Map.Entry<MemberRole, Account> member : members.entrySet()) {
                        if (action.allows(member.getKey())) continue;
                        checked++;
                        MockHttpServletRequestBuilder request = MockMvcRequestBuilders
                                .request(method.name(), java.net.URI.create(url))
                                .header("X-Forwarded-For", ip());
                        boolean safe = SAFE.contains(method.name());
                        if (!safe) request.contentType(MediaType.APPLICATION_JSON);
                        int status = status(request, member.getValue().accessToken(), safe ? null : "{}");
                        if (status != 403) {
                            leaks.add(member.getKey() + " " + method + " " + pattern + " (" + action + ") → " + status);
                        }
                    }
                }
            }
        }
        assertThat(checked).as("couples rôle-route contrôlés").isGreaterThan(80);
        assertThat(leaks).as("routes ouvertes à un rôle qui n'y a pas droit").isEmpty();
    }
}
