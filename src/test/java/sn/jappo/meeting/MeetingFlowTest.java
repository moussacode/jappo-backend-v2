package sn.jappo.meeting;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Séances : planifier, voir, être prévenu, entrer dans la salle, présence, compte rendu, annuler (docs/api.md, § 8.8). */
class MeetingFlowTest extends IntegrationTest {

    private Account admin;
    private Account coach;
    private Account otherCoach;
    private Account fatou;
    private Account awa;
    private String cohortA;
    private String enrollmentFatou;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Séances");
        coach = invite(admin, "FACILITATOR");
        otherCoach = invite(admin, "FACILITATOR");
        String program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Séance de cadrage\",\"kind\":\"SESSION\"}", 201);
        cohortA = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(5), today().plusDays(80), coach.memberId()), 201));
        String cohortB = id(post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte B","startDate":"%s","plannedEndDate":"%s","facilitatorIds":["%s"]}
                """.formatted(today().minusDays(5), today().plusDays(80), otherCoach.memberId()), 201));
        fatou = joinCohort(cohortA, "AgriFresh", "Fatou");
        awa = joinCohort(cohortB, "Kaay", "Awa");
        enrollmentFatou = get(admin, "/projects?cohortId=" + cohortA, 200).get("items").get(0).get("enrollmentId").asString();
    }

    @Test
    void le_coach_planifie_l_entrepreneur_entre_dans_la_salle() throws Exception {
        String startsSoon = clock.instant().plus(Duration.ofMinutes(10)).toString();
        JsonNode meeting = post(coach, "/meetings", create("Point d'étape", startsSoon, "ONLINE", null, enrollmentFatou, fatou), 201);
        String id = id(meeting);
        assertThat(meeting.get("status").asString()).isEqualTo("UPCOMING");
        assertThat(meeting.get("context").get("cohortName").asString()).isEqualTo("Cohorte A");
        assertThat(meeting.get("context").get("projectName").asString()).isEqualTo("AgriFresh");
        assertThat(meeting.get("host").get("memberId").asString()).isEqualTo(coach.memberId().toString());
        assertThat(meeting.get("participants")).hasSize(1);
        assertThat(meeting.get("canManage").asBoolean()).isTrue();
        assertThat(meeting.get("canJoin").asBoolean()).isTrue();

        // L'entrepreneur la voit et en est prévenu, avec un lien vers Mon parcours
        JsonNode mine = get(fatou, "/meetings", 200);
        assertThat(titles(mine)).containsExactly("Point d'étape");
        assertThat(mine.get("items").get(0).get("canManage").asBoolean()).isFalse();
        JsonNode bell = get(fatou, "/notifications", 200).get("items").get(0);
        assertThat(bell.get("type").asString()).isEqualTo("meeting.scheduled");
        assertThat(bell.get("payload").get("title").asString()).contains("vous invite à « Point d'étape »");
        assertThat(bell.get("payload").get("excerpt").asString()).contains("En visio");
        assertThat(bell.get("payload").get("link").get("path").asString()).isEqualTo("parcours");
        assertThat(bell.get("payload").get("link").get("query").get("seance").asString()).isEqualTo(id);

        // Un autre coach ne la voit pas ; une entrepreneuse d'une autre cohorte ne peut pas y être invitée
        get(otherCoach, "/meetings/" + id, 404);
        assertThat(titles(get(otherCoach, "/meetings?cohortId=" + cohortA, 200))).isEmpty();
        post(coach, "/meetings", create("Hors cohorte", startsSoon, "ONLINE", null, enrollmentFatou, awa), 422);
        post(fatou, "/meetings", create("Non", startsSoon, "ONLINE", null, null), 403);
        // Le coach voit toutes les séances de sa cohorte ; l'admin aussi
        assertThat(titles(get(coach, "/meetings?cohortId=" + cohortA, 200))).containsExactly("Point d'étape");
        assertThat(titles(get(admin, "/meetings", 200))).containsExactly("Point d'étape");

        // Personnes à inviter : l'équipe et les porteurs du projet, pas ceux des autres cohortes
        JsonNode candidates = get(coach, "/meetings/candidates?cohortId=" + cohortA, 200).get("items");
        List<String> names = new ArrayList<>();
        candidates.forEach(c -> names.add(c.get("firstName").asString() + (c.get("projectName").isNull() ? "" : " · " + c.get("projectName").asString())));
        assertThat(names).contains("Fatou · AgriFresh").doesNotContain("Awa · Kaay");

        // Entrer dans la salle : jeton LiveKit pour cette salle seulement, et présence notée
        JsonNode join = post(fatou, "/meetings/" + id + "/join", null, 200);
        assertThat(join.get("url").asString()).isEqualTo("wss://livekit.test");
        Claims claims = Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor("test-secret-livekit-0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8)))
                .clock(() -> java.util.Date.from(clock.instant()))
                .build().parseSignedClaims(join.get("token").asString()).getPayload();
        assertThat(claims.getIssuer()).isEqualTo("APItest");
        assertThat(claims.getSubject()).isEqualTo(fatou.memberId().toString());
        assertThat(claims.get("name", String.class)).isEqualTo("Fatou Nom");
        @SuppressWarnings("unchecked")
        Map<String, Object> video = claims.get("video", Map.class);
        assertThat((String) video.get("room")).startsWith("jappo-");
        assertThat(video.get("roomJoin")).isEqualTo(true);
        assertThat(video.get("roomAdmin")).isEqualTo(false);
        assertThat(get(coach, "/meetings/" + id, 200).get("participants").get(0).get("attendedAt").isNull()).isFalse();
        post(otherCoach, "/meetings/" + id + "/join", null, 404);

        // L'entrepreneur ne modifie pas ; le coach déplace la séance, l'entrepreneur est prévenu
        patch(fatou, "/meetings/" + id, plan("Point d'étape", startsSoon, "ONLINE", null), 403);
        String later = clock.instant().plus(Duration.ofHours(2)).toString();
        JsonNode moved = patch(coach, "/meetings/" + id, plan("Point d'étape", later, "ONLINE", null), 200);
        assertThat(moved.get("canJoin").asBoolean()).isFalse();
        // Admise dans la salle, qui n'est pas encore ouverte : l'écran attend l'heure tout seul
        assertThat(get(fatou, "/meetings/" + id, 200).get("canEnter").asBoolean()).isTrue();
        assertThat(get(otherCoach, "/meetings?cohortId=" + cohortA, 200).get("items")).isEmpty();
        assertThat(types(get(fatou, "/notifications", 200))).contains("meeting.updated");
        JsonNode tooEarly = post(fatou, "/meetings/" + id + "/join", null, 409);
        assertThat(tooEarly.get("code").asString()).isEqualTo("MEETING_NOT_OPEN");

        // En présentiel, le lieu est obligatoire
        patch(coach, "/meetings/" + id, plan("Point d'étape", later, "IN_PERSON", " "), 422);

        // Annuler : l'entrepreneur est prévenu, on n'entre plus
        JsonNode cancelled = post(coach, "/meetings/" + id + "/cancel", null, 200);
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(types(get(fatou, "/notifications", 200))).contains("meeting.cancelled");
        post(fatou, "/meetings/" + id + "/join", null, 409);
        patch(coach, "/meetings/" + id, plan("Point d'étape", later, "ONLINE", null), 409);
    }

    @Test
    void presence_et_compte_rendu_d_une_seance_en_presentiel() throws Exception {
        String past = clock.instant().minus(Duration.ofHours(3)).toString();
        JsonNode meeting = post(admin, "/meetings", create("Atelier pitch", past, "IN_PERSON", "Simplon, Dakar", null, fatou, coach), 201);
        String id = id(meeting);
        assertThat(meeting.get("status").asString()).isEqualTo("ENDED");
        assertThat(meeting.get("location").asString()).isEqualTo("Simplon, Dakar");
        assertThat(meeting.get("joinOpensAt").isNull()).isTrue();

        JsonNode present = put(admin, "/meetings/" + id + "/attendance/" + fatou.memberId(), "{\"present\":true}", 200);
        assertThat(attended(present, fatou)).isTrue();
        assertThat(attended(present, coach)).isFalse();
        put(admin, "/meetings/" + id + "/attendance/" + awa.memberId(), "{\"present\":true}", 404);

        JsonNode summary = put(admin, "/meetings/" + id + "/summary", "{\"summary\":\"Pitch à retravailler : marché.\"}", 200);
        assertThat(summary.get("summary").asString()).isEqualTo("Pitch à retravailler : marché.");
        assertThat(get(fatou, "/meetings/" + id, 200).get("summary").asString()).startsWith("Pitch");
        // Le coach invité voit la séance mais ne la gère pas
        put(coach, "/meetings/" + id + "/summary", "{\"summary\":\"x\"}", 403);
        post(admin, "/meetings/" + id + "/cancel", null, 409);
        post(fatou, "/meetings/" + id + "/join", null, 409);

        // Une séance à venir : pas encore de présence ; retirer un participant garde les autres
        String soon = clock.instant().plus(Duration.ofDays(2)).toString();
        String next = id(post(admin, "/meetings", create("Mentorat", soon, "ONLINE", null, null, fatou, coach), 201));
        put(admin, "/meetings/" + next + "/attendance/" + fatou.memberId(), "{\"present\":true}", 409);
        JsonNode reduced = put(admin, "/meetings/" + next + "/participants", "{\"participantIds\":[\"" + coach.memberId() + "\"]}", 200);
        assertThat(reduced.get("participants")).hasSize(1);
        get(fatou, "/meetings/" + next, 404);
    }

    @Test
    void une_seance_de_cohorte_s_ouvre_aussi_a_ceux_qui_la_rejoignent_ensuite() throws Exception {
        String soon = clock.instant().plus(Duration.ofMinutes(5)).toString();
        String plan = "{\"title\":\"Masterclass\",\"startsAt\":\"%s\",\"durationMinutes\":60,\"mode\":\"ONLINE\",\"audience\":\"COHORT\"}"
                .formatted(soon);
        // Toute la cohorte : il faut la cohorte
        post(coach, "/meetings", "{\"plan\":%s,\"participantIds\":[]}".formatted(plan), 422);
        JsonNode meeting = post(coach, "/meetings", "{\"plan\":%s,\"cohortId\":\"%s\",\"participantIds\":[]}".formatted(plan, cohortA), 201);
        String id = id(meeting);
        assertThat(meeting.get("audience").asString()).isEqualTo("COHORT");
        assertThat(attended(meeting, fatou)).isFalse();
        assertThat(types(get(fatou, "/notifications", 200))).contains("meeting.scheduled");

        // Une entrepreneuse arrivée après la planification la voit et entre dans la salle
        Account late = joinCohort(cohortA, "Sunu Lait", "Khady");
        assertThat(titles(get(late, "/meetings", 200))).containsExactly("Masterclass");
        assertThat(get(late, "/meetings/" + id, 200).get("canJoin").asBoolean()).isTrue();
        post(late, "/meetings/" + id + "/join", null, 200);
        assertThat(attended(get(coach, "/meetings/" + id, 200), late)).isTrue();

        // Une autre cohorte n'y a pas accès
        assertThat(titles(get(awa, "/meetings", 200))).isEmpty();
        post(awa, "/meetings/" + id + "/join", null, 404);

        // L'équipe d'un projet : ses porteurs, pas les autres de la cohorte
        String projectPlan = plan.replace("COHORT", "PROJECT").replace("Masterclass", "Point AgriFresh");
        String point = id(post(coach, "/meetings", "{\"plan\":%s,\"enrollmentId\":\"%s\",\"participantIds\":[]}"
                .formatted(projectPlan, enrollmentFatou), 201));
        get(fatou, "/meetings/" + point, 200);
        get(late, "/meetings/" + point, 404);
    }

    private static boolean attended(JsonNode meeting, Account who) {
        for (JsonNode p : meeting.get("participants")) {
            if (p.get("memberId").asString().equals(who.memberId().toString())) return !p.get("attendedAt").isNull();
        }
        throw new AssertionError("participant absent");
    }

    private static String plan(String title, String startsAt, String mode, String location) {
        return """
                {"title":"%s","startsAt":"%s","durationMinutes":60,"mode":"%s","location":%s}
                """.formatted(title, startsAt, mode, location == null ? "null" : "\"" + location + "\"");
    }

    private static String create(String title, String startsAt, String mode, String location, String enrollmentId, Account... participants) {
        List<String> ids = new ArrayList<>();
        for (Account a : participants) ids.add("\"" + a.memberId() + "\"");
        return """
                {"plan":%s,"enrollmentId":%s,"participantIds":[%s]}
                """.formatted(plan(title, startsAt, mode, location), enrollmentId == null ? "null" : "\"" + enrollmentId + "\"",
                String.join(",", ids));
    }

    private static List<String> types(JsonNode bell) {
        List<String> values = new ArrayList<>();
        bell.get("items").forEach(i -> values.add(i.get("type").asString()));
        return values;
    }

    private static List<String> titles(JsonNode list) {
        List<String> values = new ArrayList<>();
        list.get("items").forEach(i -> values.add(i.get("title").asString()));
        return values;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private Account joinCohort(String cohortId, String projectName, String firstName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(admin, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"%s\",\"lastName\":\"Nom\",\"password\":\"%s\"}".formatted(firstName, PASSWORD), 200));
        return new Account(email, accepted.get("accessToken").asString(), null,
                java.util.UUID.fromString(accepted.get("organizationId").asString()),
                java.util.UUID.fromString(accepted.get("memberId").asString()));
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return read(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode patch(Account who, String path, String body, int status) throws Exception {
        return read(perform(patchRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode put(Account who, String path, String body, int status) throws Exception {
        return read(perform(putRequest(org(who, path)), who.accessToken(), body, status));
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
