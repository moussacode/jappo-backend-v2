package sn.jappo.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import sn.jappo.support.IntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Audit de sécurité (scan OWASP ZAP) : une requête bizarre reçoit un refus propre, jamais une
 * erreur 500. Une 500 remplit les journaux et laisse croire à une faille exploitable.
 */
class MalformedRequestSecurityTest extends IntegrationTest {

    @Test
    void un_parametre_trop_long_est_refuse_en_422() throws Exception {
        String longInvite = "x".repeat(300);
        int status = status(getRequest("/api/v1/meeting-links/code?invite=" + longInvite).header("X-Forwarded-For", ip()), null, null);
        assertThat(status).isEqualTo(422);
    }

    @Test
    void un_envoi_de_fichier_tronque_est_refuse_en_400() throws Exception {
        Account admin = signupAdmin("Structure envoi tronqué");
        String truncated = "--frontiere\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.pdf\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n%PDF-1.4 début sans fin";
        int status = status(postRequest(org(admin, "/files"))
                .contentType("multipart/form-data; boundary=frontiere")
                .content(truncated), admin.accessToken(), null);
        assertThat(status).isEqualTo(400);
    }

    @Test
    void un_type_de_contenu_inattendu_est_refuse_en_415() throws Exception {
        Account admin = signupAdmin("Structure type inattendu");
        int status = status(postRequest(org(admin, "/programs"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("title=Programme"), admin.accessToken(), null);
        assertThat(status).isEqualTo(415);
    }
}
