package sn.jappo.shared.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Configuration applicative, lue depuis les variables d'environnement (voir .env.example).
 *
 * @param frontendUrl   adresse du front-end (liens des emails, CORS, contrôle de l'origine)
 * @param errorBaseUrl  base des URL « type » des erreurs ; vide = about:blank
 * @param jwt           jetons d'accès et de renouvellement
 * @param cookieSecure  cookie de renouvellement en Secure (false seulement en local, en http)
 */
@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @NotBlank String frontendUrl,
        String errorBaseUrl,
        Jwt jwt,
        boolean cookieSecure,
        Invitation invitation
) {
    public record Jwt(@NotBlank String secret, Duration accessTtl, Duration refreshTtl) {
        public Jwt {
            accessTtl = accessTtl == null ? Duration.ofMinutes(15) : accessTtl;
            refreshTtl = refreshTtl == null ? Duration.ofDays(14) : refreshTtl;
        }
    }

    public record Invitation(Duration ttl) {
        public Invitation {
            ttl = ttl == null ? Duration.ofDays(7) : ttl;
        }
    }

    public AppProperties {
        invitation = invitation == null ? new Invitation(null) : invitation;
        errorBaseUrl = errorBaseUrl == null ? "" : errorBaseUrl.strip();
        frontendUrl = frontendUrl.replaceAll("/+$", "");
    }
}
