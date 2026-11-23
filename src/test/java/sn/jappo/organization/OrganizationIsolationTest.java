package sn.jappo.organization;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.jappo.organization.domain.OrganizationRepositories.InvitationRepository;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.shared.tenant.TenantContext;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Un membre de la structure A ne voit ni ne touche jamais les données de la structure B. */
class OrganizationIsolationTest extends IntegrationTest {

    @Autowired
    MemberRepository members;
    @Autowired
    InvitationRepository invitations;

    @Test
    void routes_d_une_autre_structure_repondent_404() throws Exception {
        Account adminA = signupAdmin("Structure A");
        Account adminB = signupAdmin("Structure B");
        Account coachB = invite(adminB, "FACILITATOR");
        JsonNode invitationB = json(perform(postRequest(org(adminB, "/invitations")), adminB.accessToken(),
                "{\"items\":[{\"email\":\"%s\",\"role\":\"PARTICIPANT\"}]}".formatted(uniqueEmail("b")), 201))
                .get("items").get(0).get("invitation");
        String invitationIdB = invitationB.get("id").asString();

        // A, sur le chemin de B : la structure « n'existe pas »
        assertThat(status(getRequest(org(adminB, "")), adminA.accessToken(), null)).isEqualTo(404);
        assertThat(status(getRequest(org(adminB, "/members")), adminA.accessToken(), null)).isEqualTo(404);
        assertThat(status(patchRequest(org(adminB, "")), adminA.accessToken(), "{\"name\":\"Pirate\"}")).isEqualTo(404);

        // A, sur son propre chemin, avec des identifiants de B : introuvables
        assertThat(status(getRequest(org(adminA, "/members/" + coachB.memberId())), adminA.accessToken(), null)).isEqualTo(404);
        assertThat(status(patchRequest(org(adminA, "/members/" + coachB.memberId())), adminA.accessToken(),
                "{\"role\":\"ADMIN\"}")).isEqualTo(404);
        assertThat(status(deleteRequest(org(adminA, "/members/" + coachB.memberId())), adminA.accessToken(), null)).isEqualTo(404);
        assertThat(status(deleteRequest(org(adminA, "/invitations/" + invitationIdB)), adminA.accessToken(), null)).isEqualTo(404);
        assertThat(status(postRequest(org(adminA, "/invitations/" + invitationIdB + "/resend")), adminA.accessToken(), null)).isEqualTo(404);

        // La liste des membres de A ne contient personne de B
        JsonNode listA = json(perform(getRequest(org(adminA, "/members")), adminA.accessToken(), null, 200));
        assertThat(listA.get("page").get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void le_filtre_hibernate_isole_les_lectures_par_identifiant() throws Exception {
        Account adminA = signupAdmin("Filtre A");
        Account adminB = signupAdmin("Filtre B");
        UUID memberB = adminB.memberId();

        assertThat(TenantContext.callAs(adminA.organizationId(), () -> members.findById(memberB))).isEmpty();
        assertThat(TenantContext.callAs(adminB.organizationId(), () -> members.findById(memberB))).isPresent();
        // Sans structure active : rien n'est visible
        assertThat(members.findById(memberB)).isEmpty();
        assertThat(TenantContext.callAs(adminA.organizationId(), () -> members.findAll()))
                .allMatch(m -> m.getOrganizationId().equals(adminA.organizationId()));
    }

    @Test
    void un_membre_retire_perd_l_acces_immediatement() throws Exception {
        Account admin = signupAdmin("Retrait");
        Account coach = invite(admin, "FACILITATOR");
        assertThat(status(getRequest(org(coach, "")), coach.accessToken(), null)).isEqualTo(200);
        perform(deleteRequest(org(admin, "/members/" + coach.memberId())), admin.accessToken(), null, 204);
        assertThat(status(getRequest(org(coach, "")), coach.accessToken(), null)).isEqualTo(404);
        JsonNode me = json(perform(getRequest("/api/v1/me"), coach.accessToken(), null, 200));
        assertThat(me.get("memberships")).isEmpty();
    }
}
