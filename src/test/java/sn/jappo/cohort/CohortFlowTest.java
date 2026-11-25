package sn.jappo.cohort;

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

/** Cohortes, participations, progression, clôture et promotion (docs/produit.md, § 5.1, 5.5, 5.6, 6.3 à 6.8). */
class CohortFlowTest extends IntegrationTest {

    private Account admin;
    private String program;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Cohortes");
        program = id(post(admin, "/programs", "{\"title\":\"Pré-incubation\"}", 201));
        String step1 = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Idée\"}", 201));
        String step2 = id(post(admin, "/programs/" + program + "/steps", "{\"title\":\"Prototype\"}", 201));
        post(admin, "/steps/" + step1 + "/activities", "{\"title\":\"Atelier idéation\",\"kind\":\"WORKSHOP\",\"dueOffsetDays\":7}", 201);
        post(admin, "/steps/" + step1 + "/activities", "{\"title\":\"Problème\",\"kind\":\"TASK\",\"deliverableFormat\":\"TEXT\"}", 201);
        post(admin, "/steps/" + step2 + "/activities", "{\"title\":\"Pitch\",\"kind\":\"SESSION\"}", 201);
    }

    private JsonNode post(Account who, String path, String body, int status) throws Exception {
        return json(perform(postRequest(org(who, path)), who.accessToken(), body, status));
    }

    private JsonNode get(Account who, String path, int status) throws Exception {
        return json(perform(getRequest(org(who, path)), who.accessToken(), null, status));
    }

    private static String id(JsonNode node) {
        return node.get("id").asString();
    }

    /** Aujourd'hui selon l'horloge de l'application (figée pendant les tests), dans le fuseau de la structure. */
    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of("Africa/Dakar"));
    }

    private JsonNode launch(String programId, String name, LocalDate start, String... coaches) throws Exception {
        String ids = coaches.length == 0 ? "" : "\"" + String.join("\",\"", coaches) + "\"";
        return post(admin, "/programs/" + programId + "/cohorts", """
                {"name":"%s","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[%s]}
                """.formatted(name, start, start.plusDays(90), ids), 201);
    }

    /** Invite un entrepreneur dans la cohorte et lui fait accepter : son projet et sa participation sont créés. */
    private Account joinCohort(Account inviter, String cohortId, String projectName) throws Exception {
        String email = uniqueEmail("porteur");
        JsonNode result = post(inviter, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s","proposedProjectName":"%s"}]}
                """.formatted(email, cohortId, projectName), 201);
        assertThat(result.get("items").get(0).get("errorCode").isNull()).as(result.toString()).isTrue();
        String token = mailer.lastToken(email, "/invitation/");
        MvcResult accepted = perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(PASSWORD), 200);
        JsonNode body = json(accepted);
        return new Account(email, body.get("accessToken").asString(), null, admin.organizationId(),
                java.util.UUID.fromString(body.get("memberId").asString()));
    }

    @Test
    void lancer_copie_le_contenu_et_calcule_les_echeances() throws Exception {
        LocalDate start = today().minusDays(3);
        JsonNode cohort = launch(program, "Cohorte A", start);
        assertThat(cohort.get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(launch(program, "Cohorte B", today().plusDays(10)).get("status").asString()).isEqualTo("UPCOMING");

        JsonNode content = get(admin, "/cohorts/" + id(cohort) + "/content", 200);
        assertThat(content.get("items").size()).isEqualTo(2);
        JsonNode atelier = content.get("items").get(0).get("activities").get(0);
        assertThat(atelier.get("dueDate").asString()).isEqualTo(start.plusDays(7).toString());

        // Modifier le programme ne change pas la cohorte déjà lancée (copie)
        post(admin, "/programs/" + program + "/steps", "{\"title\":\"Pitch final\"}", 201);
        assertThat(get(admin, "/cohorts/" + id(cohort) + "/content", 200).get("items").size()).isEqualTo(2);

        // Échéance ajustée à la main, puis date de début déplacée : seules les autres suivent
        perform(patchRequest(org(admin, "/cohort-activities/" + atelier.get("id").asString())), admin.accessToken(),
                "{\"dueDateOverride\":\"" + start.plusDays(20) + "\"}", 200);
        perform(patchRequest(org(admin, "/cohorts/" + id(cohort))), admin.accessToken(), """
                {"version":%d,"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s"}
                """.formatted(cohort.get("version").asInt(), start.minusDays(10), start.plusDays(80)), 200);
        JsonNode moved = get(admin, "/cohorts/" + id(cohort) + "/content", 200).get("items").get(0).get("activities").get(0);
        assertThat(moved.get("dueDate").asString()).isEqualTo(start.plusDays(20).toString());

        // Doublon de nom, dates à l'envers
        post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte A","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(start, start.plusDays(5)), 409);
        post(admin, "/programs/" + program + "/cohorts", """
                {"name":"Cohorte Z","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(start, start.minusDays(5)), 422);

        // Un programme qui a des cohortes ne se supprime plus : il s'archive
        perform(deleteRequest(org(admin, "/programs/" + program)), admin.accessToken(), null, 409);
    }

    @Test
    void invitation_dans_une_cohorte_puis_progression() throws Exception {
        JsonNode cohort = launch(program, "Cohorte A", today().minusDays(10));
        Account fatou = joinCohort(admin, id(cohort), "AgriFresh");

        JsonNode enrollments = get(admin, "/cohorts/" + id(cohort) + "/enrollments", 200).get("items");
        assertThat(enrollments.size()).isEqualTo(1);
        JsonNode e = enrollments.get(0);
        assertThat(e.get("projectName").asString()).isEqualTo("AgriFresh");
        assertThat(e.get("holders").get(0).get("firstName").asString()).isEqualTo("Fatou");
        assertThat(e.get("progress").asInt()).isZero();
        assertThat(e.get("currentStep").get("title").asString()).isEqualTo("Idée");
        assertThat(e.get("lateCount").asInt()).isEqualTo(1); // l'atelier (J+7) est dépassé

        // Mon parcours : l'entrepreneur marque l'atelier fait ; une activité à livrable ne se marque pas
        JsonNode journey = get(fatou, "/my-journey", 200).get("items").get(0);
        String enrollmentId = journey.get("enrollment").get("id").asString();
        assertThat(journey.get("steps").size()).isEqualTo(2);
        JsonNode done = json(perform(putRequest(org(fatou, "/enrollments/" + enrollmentId + "/completions/" + activityId(journey, "Atelier idéation"))),
                fatou.accessToken(), null, 200));
        assertThat(done.get("progress").asInt()).isEqualTo(33); // 1 sur 3 obligatoires
        assertThat(done.get("lateCount").asInt()).isZero();
        perform(putRequest(org(fatou, "/enrollments/" + enrollmentId + "/completions/" + activityId(journey, "Problème"))), fatou.accessToken(), null, 409);

        // Tableau de bord du programme : le projet est à l'étape « Idée » (la tâche à livrable reste à faire)
        JsonNode dashboard = get(admin, "/programs/" + program + "/dashboard", 200);
        assertThat(dashboard.get("distribution").get(0).get("projects").asInt()).isEqualTo(1);
        assertThat(dashboard.get("cohorts").get(0).get("averageProgress").asInt()).isEqualTo(33);

        // Un entrepreneur ne voit pas la liste des cohortes
        get(fatou, "/cohorts", 403);
    }

    private static String activityId(JsonNode journey, String title) {
        for (JsonNode step : journey.get("steps")) for (JsonNode a : step.get("activities")) {
            if (a.get("title").asString().equals(title)) return a.get("id").asString();
        }
        throw new AssertionError(title);
    }

    @Test
    void fiche_d_un_projet_visible_par_l_admin_le_coach_de_la_cohorte_et_le_porteur() throws Exception {
        Account coach = invite(admin, "FACILITATOR");
        Account otherCoach = invite(admin, "FACILITATOR");
        JsonNode cohort = launch(program, "Cohorte A", today().minusDays(2), coach.memberId().toString());
        JsonNode otherCohort = launch(program, "Cohorte B", today().minusDays(2));
        Account holder = joinCohort(admin, id(cohort), "AgriFresh");
        Account stranger = joinCohort(admin, id(otherCohort), "Autre projet");
        String enrollment = get(admin, "/cohorts/" + id(cohort) + "/enrollments", 200).get("items").get(0).get("id").asString();
        String project = get(admin, "/cohorts/" + id(cohort) + "/enrollments", 200).get("items").get(0).get("projectId").asString();

        JsonNode detail = get(admin, "/enrollments/" + enrollment, 200);
        assertThat(detail.get("project").get("title").asString()).isEqualTo("AgriFresh");
        assertThat(detail.get("steps").size()).isEqualTo(2);
        assertThat(detail.get("path").get(0).get("cohortId").asString()).isEqualTo(id(cohort));
        get(coach, "/enrollments/" + enrollment, 200);
        get(holder, "/projects/" + project, 200);
        get(otherCoach, "/enrollments/" + enrollment, 404);
        get(stranger, "/enrollments/" + enrollment, 404);
    }

    @Test
    void un_coach_ne_voit_et_n_invite_que_dans_ses_cohortes() throws Exception {
        Account coach = invite(admin, "FACILITATOR");
        JsonNode mine = launch(program, "Cohorte du coach", today(), coach.memberId().toString());
        JsonNode other = launch(program, "Autre cohorte", today());

        List<String> names = new ArrayList<>();
        get(coach, "/cohorts", 200).get("items").forEach(c -> names.add(c.get("name").asString()));
        assertThat(names).containsExactly("Cohorte du coach");
        get(coach, "/cohorts/" + id(other), 404);
        get(coach, "/cohorts/" + id(mine) + "/enrollments", 200);

        joinCohort(coach, id(mine), "Projet du coach");
        post(coach, "/invitations", """
                {"items":[{"email":"%s","role":"PARTICIPANT","cohortId":"%s"}]}
                """.formatted(uniqueEmail("x"), id(other)), 403);
        post(coach, "/programs/" + program + "/cohorts", """
                {"name":"Interdit","startDate":"%s","plannedEndDate":"%s","facilitatorIds":[]}
                """.formatted(today(), today().plusDays(5)), 403);

        // Le tableau de bord du coach ne montre que sa cohorte
        assertThat(get(coach, "/programs/" + program + "/dashboard", 200).get("cohorts").size()).isEqualTo(1);
    }

    @Test
    void clore_avec_promotion_vers_le_programme_suivant() throws Exception {
        String next = id(post(admin, "/programs", "{\"title\":\"Incubation\"}", 201));
        String step = id(post(admin, "/programs/" + next + "/steps", "{\"title\":\"Produit\"}", 201));
        post(admin, "/steps/" + step + "/activities", "{\"title\":\"Feuille de route\",\"kind\":\"TASK\"}", 201);
        JsonNode detail = get(admin, "/programs/" + program, 200);
        perform(patchRequest(org(admin, "/programs/" + program)), admin.accessToken(), """
                {"version":%d,"title":"Pré-incubation","nextProgramId":"%s"}
                """.formatted(detail.get("version").asInt(), next), 200);

        JsonNode cohort = launch(program, "2026-A", today().minusDays(30));
        JsonNode target = launch(next, "Incubation 2026", today().plusDays(5));
        Account promoted = joinCohort(admin, id(cohort), "AgriFresh");
        joinCohort(admin, id(cohort), "SunuPay");
        JsonNode list = get(admin, "/cohorts/" + id(cohort) + "/enrollments", 200).get("items");
        String agri = null, sunu = null;
        for (JsonNode e : list) {
            if (e.get("projectName").asString().equals("AgriFresh")) agri = e.get("id").asString();
            else sunu = e.get("id").asString();
        }

        // Une issue manquante est refusée
        post(admin, "/cohorts/" + id(cohort) + "/close", "{\"outcomes\":[{\"enrollmentId\":\"" + agri + "\",\"outcome\":\"COMPLETED\"}]}", 422);

        JsonNode closed = post(admin, "/cohorts/" + id(cohort) + "/close", """
                {"outcomes":[{"enrollmentId":"%s","outcome":"PROMOTE","targetCohortId":"%s","reason":"Prêt pour l'incubation"},
                             {"enrollmentId":"%s","outcome":"ON_HOLD"}]}
                """.formatted(agri, id(target), sunu), 200);
        assertThat(closed.get("status").asString()).isEqualTo("CLOSED");

        List<String> statuses = new ArrayList<>();
        get(admin, "/cohorts/" + id(cohort) + "/enrollments", 200).get("items").forEach(e -> statuses.add(e.get("status").asString()));
        assertThat(statuses).containsExactlyInAnyOrder("PROMOTED", "ON_HOLD");
        assertThat(get(admin, "/cohorts/" + id(target) + "/enrollments", 200).get("items").size()).isEqualTo(1);

        // Le chemin du projet : Pré-incubation (promu) → Incubation (en cours)
        JsonNode path = get(promoted, "/my-journey", 200).get("items").get(0).get("path");
        assertThat(path.size()).isEqualTo(2);
        assertThat(path.get(0).get("status").asString()).isEqualTo("PROMOTED");
        assertThat(path.get(1).get("programTitle").asString()).isEqualTo("Incubation");

        // Une cohorte close ne se modifie plus ; une cohorte avec des projets ne se supprime pas
        post(admin, "/cohorts/" + id(cohort) + "/close", "{\"outcomes\":[]}", 409);
        perform(deleteRequest(org(admin, "/cohorts/" + id(cohort))), admin.accessToken(), null, 409);
        JsonNode empty = launch(program, "Vide", today().plusDays(40));
        perform(deleteRequest(org(admin, "/cohorts/" + id(empty))), admin.accessToken(), null, 204);
    }
}
