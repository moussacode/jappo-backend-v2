package sn.jappo.auth.app;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Le compte super-admin de la plateforme, créé au démarrage s'il n'existe pas (app.super-admin.*).
 * Sans mot de passe, l'application refuse de démarrer.
 */
@Validated
@ConfigurationProperties(prefix = "app.super-admin")
public record SuperAdminProperties(@NotBlank String email, @NotBlank String password) {
}
