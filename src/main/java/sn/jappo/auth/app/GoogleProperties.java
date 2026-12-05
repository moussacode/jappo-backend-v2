package sn.jappo.auth.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Connexion avec Google (app.google.*). @param clientId identifiant OAuth ; vide = connexion Google désactivée */
@ConfigurationProperties(prefix = "app.google")
public record GoogleProperties(String clientId) {

    public GoogleProperties {
        clientId = clientId == null ? "" : clientId.strip();
    }
}
