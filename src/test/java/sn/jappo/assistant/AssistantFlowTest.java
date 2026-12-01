package sn.jappo.assistant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import sn.jappo.support.TestConfig;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/** Assistant IA : tuteur de l'entrepreneur, assistant de l'équipe (docs/api.md, § 8.9). */
class AssistantFlowTest extends IntegrationTest {

    @Autowired
    private TestConfig.FakeLlm llm;

    private Account admin;
    private Account coach;
    private Account fatou;
    private Account awa;
    private String cohortA;
    private String enrollmentAwa;
    private String cohortB;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Assistant");
        coach = invite(admin, "FACILITATOR");
        String program = id(json(perform(postRequest(org(admin, "/programs")), admin.accessToken(), "{\"title\":\"Pré-incubation\"}", 201)));
        String step = id(json(perform(postRequest(org(admin, "/programs/" + program + "/steps")), admin.accessToken(), "{\"title\":\"Idée\"}", 201)));
        perform(postRequest(org(admin, "/steps/" + step + "/activities")), admin.accessToken(),
                "{\"title\":\"Formuler le problème\",\"kind\":\"TASK\",\"description\":\"Décrivez le problème de vos clients.\"}", 201);
        cohortA = id(json(perform(postRequest(org(admin, "/programs/" + program + "/cohorts")), admin.accessToken(), """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(5), today().plusDays(80), coach.memberId()), 201)));
        cohortB = id(json(perform(postRequest(org(admin, "/programs/" + program + "/cohorts")), admin.accessToken(), """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(today().minusDays(5), today().plusDays(80)), 201)));
        fatou = joinCohort(cohortA, "AgriFresh", "Fatou");
        awa = joinCohort(cohortB, "Kaay", "Awa");
        enrollmentAwa = json(perform(getRequest(org(admin, "/projects?cohortId=" + cohortB)), admin.accessToken(), null, 200))
                .get("items").get(0).get("enrollmentId").asString();
    }

    @Test
    void l_entrepreneur_parle_a_son_tuteur_qui_connait_son_projet() throws Exception {
        String sse = ask(fatou, "{\"message\":\"C'est quoi un persona ?\"}");
        assertThat(sse).contains("event:start", "event:delta", "event:done").contains("voici une ");
        String system = llm.lastPrompt.getFirst().content();
        assertThat(system).contains("tuteur", "Rédiger son livrable", "## Projet : AgriFresh", "Formuler le problème");
        assertThat(system).doesNotContain("Kaay");

        // La conversation est gardée, avec la question et la réponse ; la suite reprend l'historique
        JsonNode list = json(perform(getRequest(org(fatou, "/assistant/conversations")), fatou.accessToken(), null, 200));
        assertThat(list.get("items")).hasSize(1);
        assertThat(list.get("available").asBoolean()).isTrue();
        String conversation = list.get("items").get(0).get("id").asString();
        assertThat(list.get("items").get(0).get("title").asString()).startsWith("AgriFresh · C'est quoi un persona");
        ask(fatou, "{\"conversationId\":\"" + conversation + "\",\"message\":\"Et un MVP ?\"}");
        assertThat(llm.lastPrompt).hasSize(4);
        JsonNode messages = json(perform(getRequest(org(fatou, "/assistant/conversations/" + conversation)), fatou.accessToken(), null, 200));
        assertThat(messages.get("items")).hasSize(4);
        assertThat(messages.get("items").get(1).get("content").asString()).isEqualTo("Bonjour, voici une réponse.");

        // Ses conversations sont à elle
        perform(getRequest(org(awa, "/assistant/conversations/" + conversation)), awa.accessToken(), null, 404);
        perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(org(fatou, "/assistant/conversations/" + conversation)),
                fatou.accessToken(), null, 204);
    }

    @Test
    void chacun_reste_dans_son_perimetre() throws Exception {
        // Le projet d'une autre : introuvable ; les aides de l'équipe : refusées
        perform(postRequest(org(fatou, "/assistant/chat")), fatou.accessToken(),
                "{\"message\":\"Parle-moi de ce projet\",\"enrollmentId\":\"" + enrollmentAwa + "\"}", 404);
        perform(postRequest(org(fatou, "/assistant/chat")), fatou.accessToken(), "{\"message\":\"Un retour\",\"mode\":\"FEEDBACK\"}", 403);
        perform(postRequest(org(fatou, "/assistant/chat")), fatou.accessToken(), "{\"message\":\"  \"}", 422);

        // Le coach : assistant de l'équipe, avec sa cohorte en contexte
        ask(coach, "{\"message\":\"Prépare la séance\",\"mode\":\"SESSION\",\"cohortId\":\"" + cohortA + "\"}");
        String system = llm.lastPrompt.getFirst().content();
        assertThat(system).contains("pour l'équipe", "## Cohorte : Cohorte A", "AgriFresh", "ordre du jour");
        // Une cohorte qui n'est pas la sienne : introuvable
        perform(postRequest(org(coach, "/assistant/chat")), coach.accessToken(),
                "{\"message\":\"Et celle-ci ?\",\"cohortId\":\"" + cohortB + "\"}", 404);
    }

    /** Pose une question et attend la fin de la réponse en flux continu. */
    private String ask(Account who, String body) throws Exception {
        MvcResult started = mvc.perform(post(org(who, "/assistant/chat"))
                        .header("Authorization", "Bearer " + who.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(request().asyncStarted())
                .andReturn();
        started.getAsyncResult(10_000);
        return started.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private Account joinCohort(String cohortId, String projectName, String firstName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = json(perform(postRequest(org(admin, "/invitations")), admin.accessToken(), """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201));
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"Nom\",\"password\":\"%s\"}".formatted(firstName, PASSWORD), 200));
        return new Account(email, accepted.get("accessToken").asString(), null,
                java.util.UUID.fromString(accepted.get("organizationId").asString()),
                java.util.UUID.fromString(accepted.get("memberId").asString()));
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }
}
