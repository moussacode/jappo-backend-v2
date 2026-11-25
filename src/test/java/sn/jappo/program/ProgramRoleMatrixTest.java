package sn.jappo.program;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.jappo.support.IntegrationTest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Matrice des droits du module Programmes (docs/api.md, § 8.3). Le coach n'est pas éditeur :
 * il voit (200) mais ne modifie pas (403) ; l'entrepreneur n'a pas accès (403).
 * Les écritures visent un identifiant inconnu (404 après le contrôle de rôle) pour rester sans effet.
 */
class ProgramRoleMatrixTest extends IntegrationTest {

    private Account admin, coach, participant;
    private String program, step;

    private record Case(String label, Function<Account, MockHttpServletRequestBuilder> request, String body,
                        int asAdmin, int asCoach, int asParticipant) {
    }

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Matrice programmes");
        coach = invite(admin, "FACILITATOR");
        participant = invite(admin, "PARTICIPANT");
        program = json(perform(postRequest(org(admin, "/programs")), admin.accessToken(), "{\"title\":\"P\"}", 201)).get("id").asString();
        step = json(perform(postRequest(org(admin, "/programs/" + program + "/steps")), admin.accessToken(), "{\"title\":\"E\"}", 201))
                .get("id").asString();
    }

    @Test
    void chaque_route_applique_les_droits_attendus() throws Exception {
        String unknown = "/00000000-0000-7000-8000-000000000000";
        List<Case> cases = List.of(
                new Case("GET programmes", a -> getRequest(org(a, "/programs")), null, 200, 200, 403),
                new Case("GET programme", a -> getRequest(org(a, "/programs/" + program)), null, 200, 200, 403),
                new Case("GET contenu", a -> getRequest(org(a, "/programs/" + program + "/content")), null, 200, 200, 403),
                new Case("PATCH programme", a -> patchRequest(org(a, "/programs" + unknown)), "{\"version\":0,\"title\":\"T\"}", 404, 403, 403),
                new Case("PUT éditeurs", a -> putRequest(org(a, "/programs" + unknown + "/editors")), "{\"memberIds\":[]}", 404, 403, 403),
                new Case("POST dupliquer", a -> postRequest(org(a, "/programs" + unknown + "/duplicate")), null, 404, 403, 403),
                new Case("POST archiver", a -> postRequest(org(a, "/programs" + unknown + "/archive")), null, 404, 403, 403),
                new Case("DELETE programme", a -> deleteRequest(org(a, "/programs" + unknown)), null, 404, 403, 403),
                new Case("POST étape (non éditeur)", a -> postRequest(org(a, "/programs/" + program + "/steps")), "{\"title\":\"X\",\"position\":99}", 201, 403, 403),
                new Case("PATCH étape (non éditeur)", a -> patchRequest(org(a, "/steps/" + step)), "{\"title\":\"E\"}", 200, 403, 403),
                new Case("POST activité inconnue", a -> postRequest(org(a, "/activities" + unknown + "/duplicate")), null, 404, 404, 403));

        List<String> failures = new ArrayList<>();
        Account[] who = {admin, coach, participant};
        String[] names = {"admin", "coach", "entrepreneur"};
        for (Case c : cases) {
            int[] expected = {c.asAdmin(), c.asCoach(), c.asParticipant()};
            for (int i = 0; i < who.length; i++) {
                int actual = status(c.request().apply(who[i]), who[i].accessToken(), c.body());
                if (actual != expected[i]) failures.add(c.label() + " en " + names[i] + " : " + actual + " au lieu de " + expected[i]);
            }
        }
        assertThat(failures).isEmpty();
    }
}
