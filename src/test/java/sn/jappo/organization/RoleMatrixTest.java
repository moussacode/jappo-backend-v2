package sn.jappo.organization;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.jappo.support.IntegrationTest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Matrice des droits du module Structure (docs/api.md, § 8.2), route par route et rôle par rôle.
 * Les routes d'écriture sont appelées avec des cibles qui n'ont pas d'effet de bord sur les
 * autres lignes (identifiant inconnu → 404 après le contrôle de rôle).
 */
class RoleMatrixTest extends IntegrationTest {

    private Account admin, coach, participant;

    private record Case(String label, Function<Account, MockHttpServletRequestBuilder> request, String body,
                        int asAdmin, int asCoach, int asParticipant) {
    }

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Matrice");
        coach = invite(admin, "FACILITATOR");
        participant = invite(admin, "PARTICIPANT");
    }

    @Test
    void chaque_route_applique_les_droits_attendus() throws Exception {
        String unknown = "/00000000-0000-7000-8000-000000000000";
        List<Case> cases = List.of(
                new Case("GET structure", a -> getRequest(org(a, "")), null, 200, 200, 200),
                new Case("PATCH structure", a -> patchRequest(org(a, "")), "{\"reviewDelayDays\":6}", 200, 403, 403),
                new Case("GET membres", a -> getRequest(org(a, "/members")), null, 200, 200, 403),
                new Case("GET membre", a -> getRequest(org(a, "/members" + unknown)), null, 404, 404, 403),
                new Case("PATCH membre", a -> patchRequest(org(a, "/members" + unknown)), "{\"role\":\"FACILITATOR\"}", 404, 403, 403),
                new Case("DELETE membre", a -> deleteRequest(org(a, "/members" + unknown)), null, 404, 403, 403),
                new Case("GET invitations", a -> getRequest(org(a, "/invitations")), null, 200, 200, 403),
                // Sans cohorte : un coach n'invite des entrepreneurs que dans ses cohortes (CohortFlowTest).
                new Case("POST invitation entrepreneur", a -> postRequest(org(a, "/invitations")),
                        "{\"items\":[{\"email\":\"" + uniqueEmail("m") + "\",\"role\":\"PARTICIPANT\"}]}", 201, 403, 403),
                new Case("POST invitation coach", a -> postRequest(org(a, "/invitations")),
                        "{\"items\":[{\"email\":\"" + uniqueEmail("c") + "\",\"role\":\"FACILITATOR\"}]}", 201, 403, 403),
                new Case("POST renvoyer", a -> postRequest(org(a, "/invitations" + unknown + "/resend")), null, 404, 404, 403),
                new Case("DELETE invitation", a -> deleteRequest(org(a, "/invitations" + unknown)), null, 404, 404, 403));

        List<String> failures = new ArrayList<>();
        for (Case c : cases) {
            int[] expected = {c.asAdmin(), c.asCoach(), c.asParticipant()};
            Account[] who = {admin, coach, participant};
            String[] names = {"admin", "coach", "entrepreneur"};
            for (int i = 0; i < who.length; i++) {
                // Les corps contenant un email sont rendus uniques par rôle (pas de doublon d'invitation).
                String body = c.body() == null ? null : c.body().replace("@jappo.test", "-" + names[i] + "@jappo.test");
                int actual = status(c.request().apply(who[i]), who[i].accessToken(), body);
                if (actual != expected[i]) failures.add(c.label() + " en " + names[i] + " : " + actual + " au lieu de " + expected[i]);
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void sans_connexion_toute_route_de_structure_repond_401() throws Exception {
        assertThat(status(getRequest(org(admin, "")), null, null)).isEqualTo(401);
        assertThat(status(getRequest(org(admin, "/members")), null, null)).isEqualTo(401);
    }
}
