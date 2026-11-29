package sn.jappo.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Recherche globale ⌘K : groupes, périmètre du rôle, classement (docs/produit.md, § 4). */
class SearchFlowTest extends IntegrationTest {

    private Account admin;
    private Account coach;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Recherche");
        coach = invite(admin, "FACILITATOR");
        String programA = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + programA + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Business model canvas\",\"kind\":\"TASK\"}", 201);
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Atelier pitch\",\"kind\":\"WORKSHOP\"}", 201);
        String cohortA = id(post(admin, "/programs/" + programA + "/cohorts", """
                {"name":"Cohorte Incubés 2026","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(10), today().plusDays(80), coach.memberId()), 201));

        String programB = id(post(admin, "/programs", "{\"title\":\"Incubation\"}", 201));
        String stepB = id(post(admin, "/programs/" + programB + "/steps", "{\"title\":\"Marché\"}", 201));
        post(admin, "/steps/" + stepB + "/activities", "{\"title\":\"Étude de marché\",\"kind\":\"TASK\"}", 201);
        String cohortB = id(post(admin, "/programs/" + programB + "/cohorts", """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(today().minusDays(3), today().plusDays(90)), 201));

        String archived = id(post(admin, "/programs", "{\"title\":\"Incubation 2024\"}", 201));
        post(admin, "/programs/" + archived + "/archive", null, 200);

        joinCohort(cohortA, "AgriFresh", "Fatou", "Ndiaye");
        joinCohort(cohortA, "SunuPay", "Cheikh", "Sène");
        joinCohort(cohortB, "Incub'Eau", "Awa", "Fall");
    }

    @Test
    void cherche_dans_tous_les_groupes_selon_le_role() throws Exception {
        JsonNode r = get(admin, "/search?q=incub", 200);
        // « Incubation » commence par la recherche ; « Pré-incubation » la contient en début de mot ; l'archivé après
        assertThat(titles(r, "programs", "title")).containsExactly("Incubation", "Incubation 2024", "Pré-incubation");
        assertThat(r.get("programs").get(1).get("archived").asBoolean()).isTrue();
        assertThat(titles(r, "cohorts", "name")).containsExactly("Cohorte Incubés 2026");
        assertThat(r.get("cohorts").get(0).get("programTitle").asString()).isEqualTo("Pré-incubation");
        assertThat(titles(r, "projects", "name")).containsExactly("Incub'Eau");

        // Projet trouvé par son porteur, sans accents ni casse ; membre par son nom
        JsonNode sene = get(admin, "/search?q=SENE", 200);
        assertThat(titles(sene, "projects", "name")).containsExactly("SunuPay");
        assertThat(sene.get("projects").get(0).get("holders").asString()).isEqualTo("Cheikh");
        assertThat(sene.get("projects").get(0).get("cohortName").asString()).isEqualTo("Cohorte Incubés 2026");
        assertThat(titles(sene, "members", "lastName")).containsExactly("Sène");
        assertThat(sene.get("members").get(0).get("role").asString()).isEqualTo("PARTICIPANT");

        // Activités des programmes actifs, avec leur étape et leur programme
        JsonNode market = get(admin, "/search?q=marche", 200);
        assertThat(titles(market, "activities", "title")).containsExactly("Étude de marché");
        assertThat(market.get("activities").get(0).get("stepTitle").asString()).isEqualTo("Marché");
        assertThat(market.get("activities").get(0).get("programTitle").asString()).isEqualTo("Incubation");

        // Le coach : ses cohortes et leurs projets, pas la liste des membres
        JsonNode mine = get(coach, "/search?q=incub", 200);
        assertThat(titles(mine, "cohorts", "name")).containsExactly("Cohorte Incubés 2026");
        assertThat(titles(mine, "projects", "name")).isEmpty();
        assertThat(titles(get(coach, "/search?q=pay", 200), "projects", "name")).containsExactly("SunuPay");
        assertThat(get(coach, "/search?q=sene", 200).get("members").size()).isZero();
        assertThat(titles(get(coach, "/search?q=pitch", 200), "activities", "title")).containsExactly("Atelier pitch");

        // Limite par groupe, recherche vide, bornes
        assertThat(get(admin, "/search?q=incub&limit=1", 200).get("programs").size()).isEqualTo(1);
        assertThat(get(admin, "/search?q=%20", 200).get("programs").size()).isZero();
        get(admin, "/search?q=a&limit=50", 422);
        get(admin, "/search?q=" + "a".repeat(101), 422);
        Account participant = invite(admin, "PARTICIPANT");
        get(participant, "/search?q=a", 403);
    }

    @Test
    void classement_par_proximite() {
        assertThat(SearchService.score("incubation", "incub")).isZero();
        assertThat(SearchService.score("pre-incubation", "incub")).isEqualTo(1);
        assertThat(SearchService.score("pre incubation", "incub")).isEqualTo(1);
        assertThat(SearchService.score("sunupay", "pay")).isEqualTo(2);
        assertThat(SearchService.score("agrifresh", "pay")).isEqualTo(-1);
        assertThat(SearchService.normalize("  Étude de MARCHÉ ")).isEqualTo("etude de marche");
    }

    private static List<String> titles(JsonNode response, String group, String field) {
        List<String> values = new ArrayList<>();
        response.get(group).forEach(i -> values.add(i.get(field).asString()));
        return values;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private void joinCohort(String cohortId, String projectName, String firstName, String lastName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"%s\",\"password\":\"%s\"}".formatted(firstName, lastName, PASSWORD), 200));
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, path)), who.accessToken(), body, status));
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
