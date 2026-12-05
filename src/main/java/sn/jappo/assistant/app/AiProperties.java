package sn.jappo.assistant.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Modèle de langage de l'assistant (app.ai.*) : un fournisseur principal compatible OpenAI et,
 * facultatif, un fournisseur de secours utilisé quand le premier refuse (quota, panne).
 *
 * @param baseUrl   adresse de l'API du fournisseur principal (OpenRouter par défaut)
 * @param apiKey    sa clé ; vide = assistant indisponible
 * @param model     le modèle demandé
 * @param reasoning demander au modèle de raisonner avant de répondre (OpenRouter seulement)
 * @param fallback  fournisseur de secours, ignoré s'il n'a pas d'adresse, de clé et de modèle
 */
@ConfigurationProperties(prefix = "app.ai")
public record AiProperties(String baseUrl, String apiKey, String model, boolean reasoning, Provider fallback) {

    public record Provider(String baseUrl, String apiKey, String model) {
        public Provider {
            baseUrl = baseUrl == null ? "" : baseUrl;
            apiKey = apiKey == null ? "" : apiKey;
            model = model == null ? "" : model;
        }
    }

    public AiProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://openrouter.ai/api/v1" : baseUrl;
        apiKey = apiKey == null ? "" : apiKey;
        model = model == null ? "" : model;
        fallback = fallback == null ? new Provider(null, null, null) : fallback;
    }
}
