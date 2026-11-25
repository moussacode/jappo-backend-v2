package sn.jappo.program;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Programmes et contenu (docs/produit.md, § 5.2, 6.1, 6.2 ; docs/api.md, § 8.3). */
class ProgramFlowTest extends IntegrationTest {

    private Account admin;

    @BeforeEach
    void structure() throws Exception {
        admin = signupAdmin("Programmes");
    }

    private JsonNode createProgram(Account who, String title) throws Exception {
        return json(perform(postRequest(org(who, "/programs")), who.accessToken(), "{\"title\":\"" + title + "\"}", 201));
    }

    private String id(JsonNode node) {
        return node.get("id").asString();
    }

    private JsonNode addStep(Account who, String programId, String title) throws Exception {
        return json(perform(postRequest(org(who, "/programs/" + programId + "/steps")), who.accessToken(),
                "{\"title\":\"" + title + "\"}", 201));
    }

    private JsonNode addActivity(Account who, String stepId, String title) throws Exception {
        return json(perform(postRequest(org(who, "/steps/" + stepId + "/activities")), who.accessToken(),
                "{\"title\":\"" + title + "\",\"kind\":\"TASK\"}", 201));
    }

    private JsonNode content(Account who, String programId) throws Exception {
        return json(perform(getRequest(org(who, "/programs/" + programId + "/content")), who.accessToken(), null, 200));
    }

    /** Titres des étapes, et pour chacune ses activités : « Étape:[a, b] ». */
    private List<String> outline(Account who, String programId) throws Exception {
        List<String> result = new ArrayList<>();
        for (JsonNode step : content(who, programId).get("items")) {
            List<String> acts = new ArrayList<>();
            step.get("activities").forEach(a -> acts.add(a.get("title").asString()));
            result.add(step.get("title").asString() + ":" + acts);
        }
        return result;
    }

    @Test
    void chaine_des_programmes_sans_boucle_et_ordre_de_la_barre_laterale() throws Exception {
        JsonNode pre = createProgram(admin, "Pré-incubation");
        JsonNode inc = createProgram(admin, "Incubation");
        JsonNode acc = createProgram(admin, "Accélération");

        // Accélération → (rien) ; Pré-incubation → Incubation → Accélération
        JsonNode updated = json(perform(patchRequest(org(admin, "/programs/" + id(inc))), admin.accessToken(),
                "{\"version\":0,\"title\":\"Incubation\",\"nextProgramId\":\"" + id(acc) + "\"}", 200));
        perform(patchRequest(org(admin, "/programs/" + id(pre))), admin.accessToken(),
                "{\"version\":0,\"title\":\"Pré-incubation\",\"nextProgramId\":\"" + id(inc) + "\"}", 200);
        assertThat(updated.get("nextProgram").get("title").asString()).isEqualTo("Accélération");

        // Boucle refusée : Accélération → Pré-incubation fermerait la chaîne
        JsonNode loop = json(perform(patchRequest(org(admin, "/programs/" + id(acc))), admin.accessToken(),
                "{\"version\":0,\"title\":\"Accélération\",\"nextProgramId\":\"" + id(pre) + "\"}", 422));
        assertThat(loop.get("errors").get(0).get("code").asString()).isEqualTo("CHAIN_LOOP");

        // Version périmée : 409
        perform(patchRequest(org(admin, "/programs/" + id(inc))), admin.accessToken(),
                "{\"version\":0,\"title\":\"Autre titre\"}", 409);

        List<String> titles = new ArrayList<>();
        json(perform(getRequest(org(admin, "/programs")), admin.accessToken(), null, 200)).get("items")
                .forEach(p -> titles.add(p.get("title").asString()));
        assertThat(titles).containsExactly("Pré-incubation", "Incubation", "Accélération");
    }

    @Test
    void etapes_et_activites_restent_ordonnees_apres_chaque_geste() throws Exception {
        String program = id(createProgram(admin, "Pré-incubation"));
        String s1 = id(addStep(admin, program, "Idée"));
        String s2 = id(addStep(admin, program, "Valeur"));
        String s3 = id(addStep(admin, program, "Prototype"));
        String a1 = id(addActivity(admin, s1, "A1"));
        String a2 = id(addActivity(admin, s1, "A2"));
        id(addActivity(admin, s1, "A3"));
        id(addActivity(admin, s2, "B1"));

        // Étape insérée en tête
        perform(postRequest(org(admin, "/programs/" + program + "/steps")), admin.accessToken(), "{\"title\":\"Cadrage\",\"position\":0}", 201);
        assertThat(outline(admin, program)).containsExactly("Cadrage:[]", "Idée:[A1, A2, A3]", "Valeur:[B1]", "Prototype:[]");

        // Déplacer une étape à la fin
        perform(postRequest(org(admin, "/steps/" + s1 + "/move")), admin.accessToken(), "{\"position\":3}", 200);
        assertThat(outline(admin, program)).containsExactly("Cadrage:[]", "Valeur:[B1]", "Prototype:[]", "Idée:[A1, A2, A3]");

        // Réordonner dans l'étape, puis envoyer vers une autre étape
        perform(postRequest(org(admin, "/activities/" + a2 + "/move")), admin.accessToken(), "{\"position\":0}", 200);
        perform(postRequest(org(admin, "/activities/" + a1 + "/move")), admin.accessToken(),
                "{\"stepId\":\"" + s2 + "\",\"position\":0}", 200);
        assertThat(outline(admin, program)).containsExactly("Cadrage:[]", "Valeur:[A1, B1]", "Prototype:[]", "Idée:[A2, A3]");

        // Dupliquer une étape (avec ses activités), juste après elle
        perform(postRequest(org(admin, "/steps/" + s2 + "/duplicate")), admin.accessToken(), null, 201);
        assertThat(outline(admin, program))
                .containsExactly("Cadrage:[]", "Valeur:[A1, B1]", "Valeur:[A1, B1]", "Prototype:[]", "Idée:[A2, A3]");

        // Supprimer puis annuler : l'élément revient à sa place
        perform(deleteRequest(org(admin, "/steps/" + s3)), admin.accessToken(), null, 204);
        perform(deleteRequest(org(admin, "/activities/" + a2)), admin.accessToken(), null, 204);
        assertThat(outline(admin, program)).containsExactly("Cadrage:[]", "Valeur:[A1, B1]", "Valeur:[A1, B1]", "Idée:[A3]");
        perform(postRequest(org(admin, "/steps/" + s3 + "/restore")), admin.accessToken(), null, 200);
        perform(postRequest(org(admin, "/activities/" + a2 + "/restore")), admin.accessToken(), null, 200);
        assertThat(outline(admin, program))
                .containsExactly("Cadrage:[]", "Valeur:[A1, B1]", "Valeur:[A1, B1]", "Prototype:[]", "Idée:[A2, A3]");

        // Les positions renvoyées sont 0, 1, 2… sans trou
        JsonNode items = content(admin, program).get("items");
        for (int i = 0; i < items.size(); i++) assertThat(items.get(i).get("position").asInt()).isEqualTo(i);
    }

    @Test
    void activite_avec_livrable_et_document_modele() throws Exception {
        String program = id(createProgram(admin, "Pré-incubation"));
        String step = id(addStep(admin, program, "Valeur"));
        String activity = id(addActivity(admin, step, "BMC v1"));
        JsonNode templates = json(perform(getRequest("/api/v1/document-templates"), admin.accessToken(), null, 200));
        assertThat(templates.size()).isEqualTo(3);
        String bmc = null;
        for (JsonNode t : templates) if (t.get("code").asString().equals("BMC")) bmc = t.get("id").asString();

        // Un document sans modèle est refusé
        JsonNode refused = json(perform(patchRequest(org(admin, "/activities/" + activity)), admin.accessToken(),
                "{\"title\":\"BMC v1\",\"kind\":\"TASK\",\"deliverableFormat\":\"DOCUMENT\"}", 422));
        assertThat(refused.get("errors").get(0).get("field").asString()).isEqualTo("documentTemplateId");

        JsonNode saved = json(perform(patchRequest(org(admin, "/activities/" + activity)), admin.accessToken(),
                "{\"title\":\"BMC v1\",\"kind\":\"TASK\",\"required\":false,\"dueOffsetDays\":30,"
                        + "\"deliverableFormat\":\"DOCUMENT\",\"documentTemplateId\":\"" + bmc + "\"}", 200));
        assertThat(saved.get("dueOffsetDays").asInt()).isEqualTo(30);
        assertThat(saved.get("required").asBoolean()).isFalse();

        // Effacer le livrable : l'état complet est envoyé, sans format
        JsonNode cleared = json(perform(patchRequest(org(admin, "/activities/" + activity)), admin.accessToken(),
                "{\"title\":\"BMC v1\",\"kind\":\"TASK\"}", 200));
        assertThat(cleared.get("deliverableFormat").isNull()).isTrue();
        assertThat(cleared.get("documentTemplateId").isNull()).isTrue();

        JsonNode detail = json(perform(getRequest(org(admin, "/programs/" + program)), admin.accessToken(), null, 200));
        assertThat(detail.get("stepCount").asInt()).isEqualTo(1);
        assertThat(detail.get("activityCount").asInt()).isEqualTo(1);
    }

    @Test
    void seuls_l_admin_et_les_coachs_editeurs_modifient_le_contenu() throws Exception {
        Account coach = invite(admin, "FACILITATOR");
        Account participant = invite(admin, "PARTICIPANT");
        String program = id(createProgram(admin, "Incubation"));
        String step = id(addStep(admin, program, "Produit"));

        // Le coach voit le programme, mais ne peut pas le modifier tant qu'il n'est pas éditeur
        JsonNode seen = json(perform(getRequest(org(coach, "/programs/" + program)), coach.accessToken(), null, 200));
        assertThat(seen.get("canEditContent").asBoolean()).isFalse();
        perform(postRequest(org(coach, "/steps/" + step + "/activities")), coach.accessToken(), "{\"title\":\"X\",\"kind\":\"TASK\"}", 403);

        // Un entrepreneur ne voit pas les programmes
        perform(getRequest(org(participant, "/programs")), participant.accessToken(), null, 403);

        // Seul un coach peut être éditeur
        perform(putRequest(org(admin, "/programs/" + program + "/editors")), admin.accessToken(),
                "{\"memberIds\":[\"" + participant.memberId() + "\"]}", 422);
        JsonNode withEditor = json(perform(putRequest(org(admin, "/programs/" + program + "/editors")), admin.accessToken(),
                "{\"memberIds\":[\"" + coach.memberId() + "\"]}", 200));
        assertThat(withEditor.get("editors").size()).isEqualTo(1);

        perform(postRequest(org(coach, "/steps/" + step + "/activities")), coach.accessToken(), "{\"title\":\"X\",\"kind\":\"TASK\"}", 201);
        assertThat(content(coach, program).get("canEdit").asBoolean()).isTrue();

        // Mais il ne gère pas le programme lui-même
        perform(postRequest(org(coach, "/programs/" + program + "/archive")), coach.accessToken(), null, 403);
    }

    @Test
    void dupliquer_archiver_supprimer_et_annuler() throws Exception {
        String program = id(createProgram(admin, "Pré-incubation"));
        String step = id(addStep(admin, program, "Idée"));
        addActivity(admin, step, "Entretiens");

        JsonNode copy = json(perform(postRequest(org(admin, "/programs/" + program + "/duplicate")), admin.accessToken(), null, 201));
        assertThat(copy.get("title").asString()).isEqualTo("Pré-incubation (copie)");
        assertThat(outline(admin, id(copy))).containsExactly("Idée:[Entretiens]");

        perform(postRequest(org(admin, "/programs/" + id(copy) + "/archive")), admin.accessToken(), null, 200);
        assertThat(json(perform(getRequest(org(admin, "/programs")), admin.accessToken(), null, 200)).get("items").size()).isEqualTo(1);
        assertThat(json(perform(getRequest(org(admin, "/programs?archived=true")), admin.accessToken(), null, 200)).get("items").size())
                .isEqualTo(1);

        perform(deleteRequest(org(admin, "/programs/" + program)), admin.accessToken(), null, 204);
        perform(getRequest(org(admin, "/programs/" + program)), admin.accessToken(), null, 404);
        perform(postRequest(org(admin, "/programs/" + program + "/restore")), admin.accessToken(), null, 200);
        assertThat(outline(admin, program)).containsExactly("Idée:[Entretiens]");
    }

    @Test
    void les_programmes_d_une_autre_structure_sont_introuvables() throws Exception {
        Account other = signupAdmin("Autre structure");
        String program = id(createProgram(admin, "Secret"));
        String step = id(addStep(admin, program, "Étape"));
        // Même identifiant, structure de l'autre admin : 404, jamais les données
        perform(getRequest(org(other, "/programs/" + program)), other.accessToken(), null, 404);
        perform(getRequest(org(other, "/programs/" + program + "/content")), other.accessToken(), null, 404);
        perform(patchRequest(org(other, "/steps/" + step)), other.accessToken(), "{\"title\":\"Piraté\"}", 404);
        assertThat(json(perform(getRequest(org(other, "/programs")), other.accessToken(), null, 200)).get("items").size()).isZero();
    }
}
