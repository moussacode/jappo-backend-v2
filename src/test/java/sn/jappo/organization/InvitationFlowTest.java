package sn.jappo.organization;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class InvitationFlowTest extends IntegrationTest {

    @Test
    void envoi_groupe_avec_resultat_ligne_par_ligne() throws Exception {
        Account admin = signupAdmin("Envoi groupé");
        Account coach = invite(admin, "FACILITATOR");
        String fresh = uniqueEmail("nouveau");
        JsonNode results = json(perform(postRequest(org(admin, "/invitations")), admin.accessToken(), """
                {"items":[{"email":"%s","role":"PARTICIPANT","proposedProjectName":"AgriFresh"},
                          {"email":"%s","role":"PARTICIPANT"},
                          {"email":"%s","role":"PARTICIPANT"}]}""".formatted(fresh, fresh, coach.email()), 201)).get("items");
        assertThat(results.get(0).get("invitation").get("status").asString()).isEqualTo("PENDING");
        assertThat(results.get(0).get("invitation").get("proposedProjectName").asString()).isEqualTo("AgriFresh");
        assertThat(results.get(1).get("errorCode").asString()).isEqualTo("DUPLICATE");
        assertThat(results.get(2).get("errorCode").asString()).isEqualTo("ALREADY_MEMBER");
    }

    @Test
    void acceptation_puis_jeton_inutilisable() throws Exception {
        Account admin = signupAdmin("Acceptation");
        String email = uniqueEmail("entrepreneur");
        perform(postRequest(org(admin, "/invitations")), admin.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"PARTICIPANT\"}]}".formatted(email), 201);
        String token = mailer.lastToken(email, "/invitation/");

        JsonNode info = json(perform(getRequest("/api/v1/invitations/" + token), null, null, 200));
        assertThat(info.get("organizationName").asString()).isEqualTo("Acceptation");
        assertThat(info.get("accountExists").asBoolean()).isFalse();

        // Mot de passe trop court : refus, l'invitation reste valable
        perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"court\"}", 422);
        JsonNode accepted = json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"Fatou\",\"lastName\":\"Ndiaye\",\"password\":\"%s\"}".formatted(PASSWORD), 200));
        String accessToken = accepted.get("accessToken").asString();
        JsonNode me = json(perform(getRequest("/api/v1/me"), accessToken, null, 200));
        assertThat(me.get("memberships").get(0).get("role").asString()).isEqualTo("PARTICIPANT");

        assertThat(json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"X\",\"lastName\":\"Y\",\"password\":\"%s\"}".formatted(PASSWORD), 409))
                .get("code").asString()).isEqualTo("INVITATION_USED");
    }

    @Test
    void invitation_annulee_ou_expiree_n_est_plus_utilisable() throws Exception {
        Account admin = signupAdmin("Annulation");
        String revokedEmail = uniqueEmail("annule");
        String expiredEmail = uniqueEmail("expire");
        JsonNode created = json(perform(postRequest(org(admin, "/invitations")), admin.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"PARTICIPANT\"},{\"email\":\"%s\",\"role\":\"PARTICIPANT\"}]}"
                        .formatted(revokedEmail, expiredEmail), 201)).get("items");
        perform(deleteRequest(org(admin, "/invitations/" + created.get(0).get("invitation").get("id").asString())),
                admin.accessToken(), null, 204);
        String accept = "{\"firstName\":\"A\",\"lastName\":\"B\",\"password\":\"%s\"}".formatted(PASSWORD);
        assertThat(status(postRequest("/api/v1/invitations/" + mailer.lastToken(revokedEmail, "/invitation/") + "/accept"),
                null, accept)).isEqualTo(410);

        clock.advance(Duration.ofDays(8));
        try {
            assertThat(status(postRequest("/api/v1/invitations/" + mailer.lastToken(expiredEmail, "/invitation/") + "/accept"),
                    null, accept)).isEqualTo(410);
            // « Renvoyer » donne un nouveau lien valable (l'admin se reconnecte : 8 jours ont passé)
            String freshToken = login(admin.email(), PASSWORD).accessToken();
            perform(postRequest(org(admin, "/invitations/" + created.get(1).get("invitation").get("id").asString() + "/resend")),
                    freshToken, null, 200);
            assertThat(status(postRequest("/api/v1/invitations/" + mailer.lastToken(expiredEmail, "/invitation/") + "/accept"),
                    null, accept)).isEqualTo(200);
        } finally {
            clock.advance(Duration.ofDays(-8));
        }
    }

    @Test
    void compte_existant_doit_se_connecter_et_l_email_doit_correspondre() throws Exception {
        Account adminA = signupAdmin("Existant A");
        Account adminB = signupAdmin("Existant B");
        // B invite l'admin de A, qui a déjà un compte
        perform(postRequest(org(adminB, "/invitations")), adminB.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"FACILITATOR\"}]}".formatted(adminA.email()), 201);
        String token = mailer.lastToken(adminA.email(), "/invitation/");
        assertThat(json(perform(postRequest("/api/v1/invitations/" + token + "/accept"), null,
                "{\"firstName\":\"A\",\"lastName\":\"B\",\"password\":\"%s\"}".formatted(PASSWORD), 409))
                .get("code").asString()).isEqualTo("ACCOUNT_EXISTS");
        // Une autre personne connectée ne peut pas l'accepter
        assertThat(status(postRequest("/api/v1/invitations/" + token + "/accept"), adminB.accessToken(), "{}")).isEqualTo(403);
        // La bonne personne, connectée : elle rejoint B, en gardant A
        perform(postRequest("/api/v1/invitations/" + token + "/accept"), adminA.accessToken(), "{}", 200);
        JsonNode me = json(perform(getRequest("/api/v1/me"), adminA.accessToken(), null, 200));
        assertThat(me.get("memberships")).hasSize(2);
    }

    @Test
    void un_coach_ne_gere_que_ses_invitations_et_la_structure_garde_un_admin() throws Exception {
        Account admin = signupAdmin("Règles");
        Account coach = invite(admin, "FACILITATOR");
        String adminInvitation = json(perform(postRequest(org(admin, "/invitations")), admin.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"PARTICIPANT\"}]}".formatted(uniqueEmail("p")), 201))
                .get("items").get(0).get("invitation").get("id").asString();
        assertThat(status(deleteRequest(org(coach, "/invitations/" + adminInvitation)), coach.accessToken(), null)).isEqualTo(403);
        JsonNode coachList = json(perform(getRequest(org(coach, "/invitations")), coach.accessToken(), null, 200));
        assertThat(coachList.get("items")).isEmpty();

        assertThat(json(perform(patchRequest(org(admin, "/members/" + admin.memberId())), admin.accessToken(),
                "{\"role\":\"FACILITATOR\"}", 409)).get("code").asString()).isEqualTo("LAST_ADMIN");
        perform(patchRequest(org(admin, "/members/" + coach.memberId())), admin.accessToken(), "{\"role\":\"ADMIN\"}", 200);
        perform(patchRequest(org(admin, "/members/" + admin.memberId())), admin.accessToken(), "{\"role\":\"FACILITATOR\"}", 200);
    }
}
