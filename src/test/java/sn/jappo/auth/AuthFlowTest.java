package sn.jappo.auth;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class AuthFlowTest extends IntegrationTest {

    private int refresh(Cookie cookie) throws Exception {
        return status(postRequest("/api/v1/auth/refresh").cookie(cookie)
                .header("X-Requested-With", "jappo").header("Origin", "http://localhost:4200"), null, null);
    }

    @Test
    void inscription_verification_connexion_puis_profil() throws Exception {
        String email = uniqueEmail("inscription");
        perform(postRequest("/api/v1/auth/signup"), null, """
                {"firstName":"Fatou","lastName":"Ndiaye","email":"%s","password":"%s","organizationName":"Kër Incubateur"}
                """.formatted(email, PASSWORD), 202);

        // Avant la vérification : connexion refusée, avec un code explicite
        JsonNode refused = json(perform(postRequest("/api/v1/auth/login"), null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD), 403));
        assertThat(refused.get("code").asString()).isEqualTo("EMAIL_NOT_VERIFIED");

        JsonNode verified = json(perform(postRequest("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200));
        assertThat(verified.get("accessToken").asString()).as("le lien de vérification fait entrer").isNotBlank();
        Account account = login(email, PASSWORD);
        assertThat(account.refreshCookie().isHttpOnly()).isTrue();
        assertThat(account.refreshCookie().getPath()).isEqualTo("/api/v1/auth");

        JsonNode me = json(perform(getRequest("/api/v1/me"), account.accessToken(), null, 200));
        assertThat(me.get("emailVerified").asBoolean()).isTrue();
        assertThat(me.get("memberships").get(0).get("organizationName").asString()).isEqualTo("Kër Incubateur");
        assertThat(me.get("memberships").get(0).get("role").asString()).isEqualTo("ADMIN");
    }

    @Test
    void inscription_avec_un_email_existant_repond_pareil_sans_creer_de_compte() throws Exception {
        Account admin = signupAdmin("Première structure");
        perform(postRequest("/api/v1/auth/signup"), null, """
                {"firstName":"X","lastName":"Y","email":"%s","password":"%s","organizationName":"Doublon"}
                """.formatted(admin.email(), PASSWORD), 202);
        assertThat(mailer.to(admin.email()).getLast().subject()).contains("existe déjà");
        JsonNode me = json(perform(getRequest("/api/v1/me"), admin.accessToken(), null, 200));
        assertThat(me.get("memberships")).hasSize(1);
    }

    @Test
    void rotation_du_jeton_de_renouvellement_et_detection_de_reutilisation() throws Exception {
        Account admin = signupAdmin("Rotation");
        Cookie first = admin.refreshCookie();

        MvcResult rotated = perform(postRequest("/api/v1/auth/refresh").cookie(first)
                .header("X-Requested-With", "jappo").header("Origin", "http://localhost:4200"), null, null, 200);
        Cookie second = rotated.getResponse().getCookie("jappo_refresh");
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        // Réutiliser l'ancien jeton (vol probable) : refus, et toute la famille est révoquée
        assertThat(refresh(first)).isEqualTo(401);
        assertThat(refresh(second)).isEqualTo(401);
    }

    @Test
    void refresh_exige_l_en_tete_anti_csrf_et_la_bonne_origine() throws Exception {
        Account admin = signupAdmin("CSRF");
        assertThat(status(postRequest("/api/v1/auth/refresh").cookie(admin.refreshCookie()), null, null)).isEqualTo(403);
        assertThat(status(postRequest("/api/v1/auth/refresh").cookie(admin.refreshCookie())
                .header("X-Requested-With", "jappo").header("Origin", "https://pirate.example"), null, null)).isEqualTo(403);
    }

    @Test
    void jeton_d_acces_expire_apres_15_minutes() throws Exception {
        Account admin = signupAdmin("Expiration");
        clock.advance(Duration.ofMinutes(16));
        try {
            assertThat(status(getRequest("/api/v1/me"), admin.accessToken(), null)).isEqualTo(401);
            assertThat(refresh(admin.refreshCookie())).isEqualTo(200);
        } finally {
            clock.advance(Duration.ofMinutes(-16));
        }
    }

    @Test
    void se_deconnecter_partout_revoque_jetons_d_acces_et_de_renouvellement() throws Exception {
        Account admin = signupAdmin("Partout");
        Account otherDevice = login(admin.email(), PASSWORD);
        perform(postRequest("/api/v1/auth/logout-everywhere"), admin.accessToken(), null, 204);
        assertThat(status(getRequest("/api/v1/me"), admin.accessToken(), null)).isEqualTo(401);
        assertThat(status(getRequest("/api/v1/me"), otherDevice.accessToken(), null)).isEqualTo(401);
        assertThat(refresh(otherDevice.refreshCookie())).isEqualTo(401);
    }

    @Test
    void mot_de_passe_oublie_puis_reinitialise() throws Exception {
        Account admin = signupAdmin("Oubli");
        // Réponse identique pour un email inconnu
        perform(postRequest("/api/v1/auth/password/forgot"), null, "{\"email\":\"inconnu@jappo.test\"}", 202);
        perform(postRequest("/api/v1/auth/password/forgot"), null, "{\"email\":\"%s\"}".formatted(admin.email()), 202);
        String token = mailer.lastToken(admin.email(), "/reinitialiser-mot-de-passe?token=");

        perform(postRequest("/api/v1/auth/password/reset"), null,
                "{\"token\":\"%s\",\"password\":\"Nouveau-mot-de-passe-2\"}".formatted(token), 204);
        assertThat(status(getRequest("/api/v1/me"), admin.accessToken(), null)).isEqualTo(401); // sessions révoquées
        login(admin.email(), "Nouveau-mot-de-passe-2");
        // Lien à usage unique
        assertThat(status(postRequest("/api/v1/auth/password/reset"), null,
                "{\"token\":\"%s\",\"password\":\"Encore-un-autre-3\"}".formatted(token))).isEqualTo(410);
    }

    @Test
    void connexion_limitee_a_5_essais_par_minute_et_message_identique() throws Exception {
        Account admin = signupAdmin("Débit");
        String body = "{\"email\":\"%s\",\"password\":\"mauvais-mot-de-passe\"}".formatted(admin.email());
        for (int i = 0; i < 5; i++) {
            JsonNode error = json(perform(postRequest("/api/v1/auth/login"), null, body, 401));
            assertThat(error.get("title").asString()).isEqualTo("Email ou mot de passe incorrect.");
        }
        MvcResult limited = perform(postRequest("/api/v1/auth/login"), null, body, 429);
        assertThat(limited.getResponse().getHeader("Retry-After")).isNotBlank();
        assertThat(json(limited).get("code").asString()).isEqualTo("RATE_LIMITED");
    }

    @Test
    void politique_de_mot_de_passe() throws Exception {
        JsonNode tooShort = json(perform(postRequest("/api/v1/auth/signup"), null, """
                {"firstName":"A","lastName":"B","email":"%s","password":"court","organizationName":"X"}
                """.formatted(uniqueEmail("court")), 422));
        assertThat(tooShort.get("errors").get(0).get("code").asString()).isEqualTo("PASSWORD_TOO_SHORT");
        JsonNode common = json(perform(postRequest("/api/v1/auth/signup"), null, """
                {"firstName":"A","lastName":"B","email":"%s","password":"azertyuiop","organizationName":"X"}
                """.formatted(uniqueEmail("courant")), 422));
        assertThat(common.get("errors").get(0).get("code").asString()).isEqualTo("PASSWORD_TOO_COMMON");
    }
}
