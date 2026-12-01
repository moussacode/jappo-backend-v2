package sn.jappo.assistant.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Appel d'un modèle compatible OpenAI (OpenRouter par défaut), réponse en flux continu (SSE) : chaque
 * morceau de texte est transmis dès qu'il arrive. Les « pensées » de certains modèles sont ignorées.
 */
@Component
public class LlmClient {

    public record Message(String role, String content) {
    }

    /** Le modèle n'a pas pu répondre : message prêt à montrer. */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(LlmClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final boolean reasoning;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public LlmClient(@Value("${app.ai.base-url:https://openrouter.ai/api/v1}") String baseUrl,
                     @Value("${app.ai.api-key:}") String apiKey, @Value("${app.ai.model:}") String model,
                     @Value("${app.ai.reasoning:false}") boolean reasoning) {
        this.baseUrl = baseUrl.strip().replaceAll("/+$", "");
        this.apiKey = apiKey.strip();
        this.model = model.strip();
        this.reasoning = reasoning;
    }

    public boolean configured() {
        return !apiKey.isEmpty() && !model.isEmpty();
    }

    public String model() {
        return model;
    }

    /** Envoie la conversation ; {@code onDelta} reçoit le texte au fil de l'eau. Renvoie la réponse complète. */
    public String stream(List<Message> messages, double temperature, Consumer<String> onDelta) {
        if (!configured()) throw new Unavailable("L'assistant n'est pas encore configuré pour cette structure.");
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("stream", true);
        body.put("temperature", temperature);
        body.put("max_tokens", 1800);
        // Sans « pensée » préalable : le premier mot arrive en moins d'une seconde (OpenRouter)
        if (!reasoning) body.putObject("reasoning").put("enabled", false);
        ArrayNode list = body.putArray("messages");
        for (Message m : messages) list.addObject().put("role", m.role()).put("content", m.content());
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(120))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("X-Title", "JAPPO")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();
        HttpResponse<Stream<String>> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofLines());
        } catch (IOException e) {
            LOG.warn("Assistant : appel du modèle impossible : {}", e.getMessage());
            throw new Unavailable("L'assistant est injoignable pour le moment. Réessayez dans un instant.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("La réponse a été interrompue.");
        }
        if (response.statusCode() != 200) {
            String detail = response.body().limit(20).reduce("", (a, b) -> a + b);
            LOG.warn("Assistant : le modèle a répondu {} : {}", response.statusCode(), detail.length() > 300 ? detail.substring(0, 300) : detail);
            throw new Unavailable(response.statusCode() == 429
                    ? "L'assistant est très sollicité. Réessayez dans une minute."
                    : "L'assistant ne peut pas répondre pour le moment. Réessayez dans un instant.");
        }
        StringBuilder full = new StringBuilder();
        Iterator<String> lines = response.body().iterator();
        while (lines.hasNext()) {
            String line = lines.next();
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).strip();
            if (data.equals("[DONE]")) break;
            JsonNode chunk;
            try {
                chunk = JSON.readTree(data);
            } catch (RuntimeException e) {
                continue;
            }
            if (chunk.has("error")) {
                LOG.warn("Assistant : erreur pendant la réponse : {}", chunk.get("error"));
                if (full.isEmpty()) throw new Unavailable("L'assistant ne peut pas répondre pour le moment. Réessayez dans un instant.");
                break;
            }
            JsonNode choices = chunk.path("choices");
            if (!choices.isArray() || choices.isEmpty()) continue;
            JsonNode content = choices.get(0).path("delta").path("content");
            if (content.isString() && !content.asString().isEmpty()) {
                full.append(content.asString());
                onDelta.accept(content.asString());
            }
        }
        if (full.isEmpty()) throw new Unavailable("L'assistant n'a rien répondu. Reformulez votre question ou réessayez.");
        return full.toString();
    }
}
