package sn.jappo.notification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.notification.app.NotificationMailer;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Notifications : qui est prévenu, cloche, préférences, emails groupés (docs/api.md, § 7 et 8.10). */
class NotificationFlowTest extends IntegrationTest {

    @Autowired
    private NotificationMailer notificationMailer;

    private Account admin;
    private Account coach;
    private Account fatou;
    private String path;

    @BeforeEach
    void cohorte() throws Exception {
        admin = signupAdmin("Notifications");
        coach = invite(admin, "FACILITATOR");
        String program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Problème\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\"}", 201);
        String cohort = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(10), today().plusDays(80), coach.memberId()), 201));
        fatou = joinCohort(cohort);
        JsonNode journey = get(fatou, "/my-journey", 200).get("items").get(0);
        String activity = journey.get("steps").get(0).get("activities").get(0).get("id").asString();
        path = "/enrollments/" + journey.get("enrollment").get("id").asString() + "/deliverables/" + activity;
        notificationMailer.sendDue(); // vide la file (invitations…)
    }

    @Test
    void chacun_est_prevenu_de_ce_qui_le_concerne() throws Exception {
        // L'admin a invité Fatou : il est prévenu de son arrivée
        JsonNode adminBell = get(admin, "/notifications", 200);
        assertThat(types(adminBell)).contains("invitation.accepted");

        // Rendu : le coach de la cohorte est prévenu, pas l'auteure
        post(fatou, path + "/submissions", "{\"text\":\"Les maraîchers perdent 30 %\"}", 201);
        JsonNode bell = get(coach, "/notifications", 200);
        assertThat(bell.get("unreadCount").asInt()).isEqualTo(1);
        JsonNode n = bell.get("items").get(0);
        assertThat(n.get("type").asString()).isEqualTo("deliverable.submitted");
        assertThat(n.get("payload").get("title").asString()).isEqualTo("AgriFresh a rendu « Problème »");
        assertThat(n.get("payload").get("link").get("path").asString()).startsWith("programmes/");
        assertThat(n.get("payload").get("link").get("query").get("vue").asString()).isEqualTo("relire");
        assertThat(get(fatou, "/notifications", 200).get("unreadCount").asInt()).isZero();

        // Correction demandée : les porteurs sont prévenus, avec un lien vers leur parcours
        post(coach, path + "/request-changes", "{\"body\":\"Chiffrez le problème.\"}", 200);
        JsonNode mine = get(fatou, "/notifications", 200).get("items").get(0);
        assertThat(mine.get("type").asString()).isEqualTo("deliverable.changes_requested");
        assertThat(mine.get("payload").get("excerpt").asString()).isEqualTo("Chiffrez le problème.");
        assertThat(mine.get("payload").get("link").get("path").asString()).isEqualTo("parcours");

        // Emails : un par personne, envoyés par la file d'envoi
        notificationMailer.sendDue();
        assertThat(mailer.to(coach.email())).anyMatch(m -> m.subject().equals("AgriFresh a rendu « Problème »"));
        assertThat(mailer.to(fatou.email())).anyMatch(m -> m.subject().contains("demande une correction") && m.body().contains("/parcours?") && m.body().contains("participation="));

        // Lu, tout lu ; la notification d'un autre est introuvable
        perform(postRequest(org(coach, "/notifications/" + id(n) + "/read")), coach.accessToken(), null, 204);
        assertThat(get(coach, "/notifications/unread-count", 200).get("unreadCount").asInt()).isZero();
        perform(postRequest(org(fatou, "/notifications/" + id(n) + "/read")), fatou.accessToken(), null, 404);
        perform(postRequest(org(fatou, "/notifications/read-all")), fatou.accessToken(), null, 204);
        assertThat(get(fatou, "/notifications?unread=true", 200).get("items").size()).isZero();
    }

    @Test
    void les_messages_rapproches_partent_dans_un_seul_email() throws Exception {
        post(coach, path + "/comments", "{\"body\":\"Pensez aux sources.\"}", 201);
        post(coach, path + "/comments", "{\"body\":\"Et aux chiffres.\"}", 201);
        assertThat(get(fatou, "/notifications", 200).get("unreadCount").asInt()).isEqualTo(2);

        // Pas d'email tout de suite : on attend d'éventuels autres messages
        int before = mailer.to(fatou.email()).size();
        notificationMailer.sendDue();
        assertThat(mailer.to(fatou.email())).hasSize(before);

        clock.advance(Duration.ofMinutes(11));
        notificationMailer.sendDue();
        assertThat(mailer.to(fatou.email())).hasSize(before + 1);
        var digest = mailer.to(fatou.email()).getLast();
        assertThat(digest.subject()).startsWith("2 nouveautés");
        assertThat(digest.body()).contains("Pensez aux sources.").contains("Et aux chiffres.");
    }

    @Test
    void les_preferences_sont_respectees() throws Exception {
        JsonNode prefs = getMe(fatou, "/me/notification-preferences").get("items");
        // Une ligne par type : livrables (5), activité ajoutée, invitation acceptée, séances (3)
        assertThat(prefs.size()).isEqualTo(10);
        perform(putRequest("/api/v1/me/notification-preferences"), fatou.accessToken(),
                "{\"items\":[{\"type\":\"deliverable.changes_requested\",\"inApp\":true,\"email\":false},"
                        + "{\"type\":\"deliverable.comment_created\",\"inApp\":false,\"email\":false}]}", 200);
        perform(putRequest("/api/v1/me/notification-preferences"), fatou.accessToken(), "{\"items\":[{\"type\":\"inconnu\",\"inApp\":true,\"email\":true}]}", 422);

        post(fatou, path + "/submissions", "{\"text\":\"v1\"}", 201);
        post(coach, path + "/request-changes", "{\"body\":\"À reprendre.\"}", 200);
        post(coach, path + "/comments", "{\"body\":\"Un détail.\"}", 201);
        int before = mailer.to(fatou.email()).size();
        clock.advance(Duration.ofMinutes(11));
        notificationMailer.sendDue();
        assertThat(mailer.to(fatou.email())).hasSize(before); // ni email de correction, ni de message
        JsonNode bell = get(fatou, "/notifications", 200);
        assertThat(types(bell)).contains("deliverable.changes_requested").doesNotContain("deliverable.comment_created");
    }

    // ------------------------------------------------------------------ outils

    private static java.util.List<String> types(JsonNode page) {
        java.util.List<String> result = new java.util.ArrayList<>();
        page.get("items").forEach(i -> result.add(i.get("type").asString()));
        return result;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private Account joinCohort(String cohortId) throws Exception {
        String email = uniqueEmail("porteur");
        post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"AgriFresh"}]}
                """.formatted(email, cohortId), 201);
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode body = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(PASSWORD), 200));
        return new Account(email, body.get("accessToken").asString(), null, admin.organizationId(), UUID.fromString(body.get("memberId").asString()));
    }

    private JsonNode post(Account who, String p, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, p)), who.accessToken(), body, status));
    }

    private JsonNode get(Account who, String p, int status) throws Exception {
        return read(perform(getRequest(org(who, p)), who.accessToken(), null, status));
    }

    private JsonNode getMe(Account who, String p) throws Exception {
        return read(perform(getRequest("/api/v1" + p), who.accessToken(), null, 200));
    }

    private static JsonNode read(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        return body.isEmpty() ? null : JSON.readTree(body);
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }
}
