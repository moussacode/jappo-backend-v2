package sn.jappo.assistant.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Appel d'un modèle compatible OpenAI (OpenRouter par défaut), réponse en flux continu (SSE) : le
 * texte est transmis dès qu'il arrive ; les appels d'outils (actions proposées par l'agent) sont
 * réassemblés à partir de leurs morceaux. Les « pensées » de certains modèles sont ignorées.
 *
 * <p>Un fournisseur de secours peut être configuré (Groq par exemple) : si le principal refuse
 * (quota atteint, surcharge, panne) avant d'avoir écrit quoi que ce soit, la même demande part chez
 * le secours. Un fournisseur qui a répondu « quota atteint » est mis de côté quelques minutes.
 */
@Component
public class LlmClient {

    /** Un appel d'outil demandé par le modèle ({@code arguments} : JSON). */
    public record ToolCall(String id, String name, String arguments) {
    }

    /**
     * Un message de la conversation envoyée au modèle : système, personne, assistant (avec ses
     * éventuels appels d'outils) ou résultat d'un outil.
     */
    public record Message(String role, String content, List<ToolCall> toolCalls, String toolCallId) {
        public Message(String role, String content) {
            this(role, content, List.of(), null);
        }

        public static Message tool(String toolCallId, String content) {
            return new Message("tool", content, List.of(), toolCallId);
        }
    }

    /** Ce que le modèle a répondu à ce tour : du texte, et peut-être des appels d'outils. */
    public record Turn(String content, List<ToolCall> toolCalls) {
    }

    /** Le modèle n'a pas pu répondre : message prêt à montrer. */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(LlmClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Un fournisseur compatible OpenAI. */
    private record Provider(String baseUrl, String apiKey, String model) {
        static Provider of(String baseUrl, String apiKey, String model) {
            return new Provider(baseUrl.strip().replaceAll("/+$", ""), apiKey.strip(), model.strip());
        }

        boolean configured() {
            return !baseUrl.isEmpty() && !apiKey.isEmpty() && !model.isEmpty();
        }

        boolean openRouter() {
            return baseUrl.contains("openrouter.ai");
        }

        String host() {
            return URI.create(baseUrl).getHost();
        }
    }

    /** Le fournisseur a refusé avant d'écrire quoi que ce soit : on peut essayer le suivant. */
    private static final class Refused extends RuntimeException {
        final boolean quota;
        /** Quota de la journée (et non de la minute) : inutile de réessayer avant demain. */
        final boolean daily;

        Refused(String message, boolean quota) {
            this(message, quota, false);
        }

        Refused(String message, boolean quota, boolean daily) {
            super(message, null, false, false);
            this.quota = quota;
            this.daily = daily;
        }
    }

    private static final Duration PAUSE_AFTER_QUOTA = Duration.ofMinutes(5);
    /** Les fournisseurs disent « per-day » (OpenRouter) ou « per day (TPD/RPD) » (Groq) pour un quota quotidien. */
    private static final java.util.regex.Pattern DAILY_LIMIT =
            java.util.regex.Pattern.compile("per[- ]day|\\b[TR]PD\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

    private final List<Provider> providers;
    private final boolean reasoning;
    private final Map<Provider, Instant> pausedUntil = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Autowired
    public LlmClient(@Value("${app.ai.base-url:https://openrouter.ai/api/v1}") String baseUrl,
                     @Value("${app.ai.api-key:}") String apiKey, @Value("${app.ai.model:}") String model,
                     @Value("${app.ai.reasoning:false}") boolean reasoning,
                     @Value("${app.ai.fallback.base-url:}") String fallbackBaseUrl,
                     @Value("${app.ai.fallback.api-key:}") String fallbackApiKey,
                     @Value("${app.ai.fallback.model:}") String fallbackModel) {
        this.providers = Stream.of(Provider.of(baseUrl, apiKey, model), Provider.of(fallbackBaseUrl, fallbackApiKey, fallbackModel))
                .filter(Provider::configured).toList();
        this.reasoning = reasoning;
        if (providers.size() > 1) LOG.info("Assistant : fournisseur de secours prêt ({})", providers.get(1).host());
    }

    public LlmClient(String baseUrl, String apiKey, String model, boolean reasoning) {
        this(baseUrl, apiKey, model, reasoning, "", "", "");
    }

    public boolean configured() {
        return !providers.isEmpty();
    }

    public String model() {
        return providers.isEmpty() ? "" : providers.get(0).model();
    }

    /** Sans outil : renvoie la réponse complète, {@code onDelta} reçoit le texte au fil de l'eau. */
    public String stream(List<Message> messages, double temperature, Consumer<String> onDelta) {
        return turn(messages, List.of(), temperature, onDelta).content();
    }

    /** Un tour de conversation, avec les outils proposés au modèle ({@code tools} au format OpenAI). */
    public Turn turn(List<Message> messages, List<ObjectNode> tools, double temperature, Consumer<String> onDelta) {
        if (!configured()) throw new Unavailable("L'assistant n'est pas encore configuré pour cette structure.");
        Instant now = Instant.now();
        List<Provider> order = new ArrayList<>(providers.stream().filter(p -> !pausedUntil.getOrDefault(p, Instant.MIN).isAfter(now)).toList());
        if (order.isEmpty()) order.addAll(providers); // tous en pause : on retente quand même
        Refused last = null;
        boolean allDaily = true;
        for (Provider provider : order) {
            try {
                Turn turn = call(provider, messages, tools, temperature, onDelta);
                pausedUntil.remove(provider);
                return turn;
            } catch (Refused e) {
                last = e;
                allDaily &= e.daily;
                if (e.quota) pausedUntil.put(provider, Instant.now().plus(PAUSE_AFTER_QUOTA));
                if (order.size() > 1) LOG.warn("Assistant : {} indisponible, essai du fournisseur suivant", provider.host());
            }
        }
        throw new Unavailable(allDaily
                ? "L'assistant a atteint son quota pour aujourd'hui. Il sera de nouveau disponible demain."
                : last.getMessage());
    }

    private Turn call(Provider provider, List<Message> messages, List<ObjectNode> tools, double temperature, Consumer<String> onDelta) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", provider.model());
        body.put("stream", true);
        body.put("temperature", temperature);
        body.put("max_tokens", 1800);
        // Sans « pensée » préalable : le premier mot arrive en moins d'une seconde (OpenRouter)
        if (!reasoning && provider.openRouter()) body.putObject("reasoning").put("enabled", false);
        ArrayNode list = body.putArray("messages");
        for (Message m : messages) {
            ObjectNode node = list.addObject().put("role", m.role());
            node.put("content", m.content() == null ? "" : m.content());
            if (m.toolCallId() != null) node.put("tool_call_id", m.toolCallId());
            if (!m.toolCalls().isEmpty()) {
                ArrayNode calls = node.putArray("tool_calls");
                for (ToolCall c : m.toolCalls()) {
                    calls.addObject().put("id", c.id()).put("type", "function")
                            .putObject("function").put("name", c.name()).put("arguments", c.arguments());
                }
            }
        }
        if (!tools.isEmpty()) {
            ArrayNode toolList = body.putArray("tools");
            tools.forEach(toolList::add);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(provider.baseUrl() + "/chat/completions"))
                .timeout(Duration.ofSeconds(120))
                .header("Authorization", "Bearer " + provider.apiKey())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("X-Title", "JAPPO")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();
        HttpResponse<Stream<String>> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofLines());
        } catch (IOException e) {
            LOG.warn("Assistant : appel de {} impossible : {}", provider.host(), e.getMessage());
            throw new Refused("L'assistant est injoignable pour le moment. Réessayez dans un instant.", false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("La réponse a été interrompue.");
        }
        if (response.statusCode() != 200) {
            String detail = response.body().limit(20).reduce("", (a, b) -> a + b);
            LOG.warn("Assistant : {} a répondu {} : {}", provider.host(), response.statusCode(), detail.length() > 300 ? detail.substring(0, 300) : detail);
            boolean quota = response.statusCode() == 429;
            boolean daily = quota && DAILY_LIMIT.matcher(detail).find();
            throw new Refused(quota
                    ? "L'assistant est très sollicité. Réessayez dans une minute."
                    : "L'assistant ne peut pas répondre pour le moment. Réessayez dans un instant.", quota, daily);
        }
        StringBuilder full = new StringBuilder();
        Map<Integer, String[]> calls = new TreeMap<>(); // index → {id, name, arguments}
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
                if (full.isEmpty() && calls.isEmpty()) {
                    throw new Refused("L'assistant ne peut pas répondre pour le moment. Réessayez dans un instant.", false);
                }
                break;
            }
            JsonNode choices = chunk.path("choices");
            if (!choices.isArray() || choices.isEmpty()) continue;
            JsonNode delta = choices.get(0).path("delta");
            JsonNode content = delta.path("content");
            if (content.isString() && !content.asString().isEmpty()) {
                full.append(content.asString());
                onDelta.accept(content.asString());
            }
            JsonNode toolCalls = delta.path("tool_calls");
            if (toolCalls.isArray()) {
                for (JsonNode c : toolCalls) {
                    int index = c.path("index").asInt(calls.size());
                    String[] acc = calls.computeIfAbsent(index, i -> new String[]{null, "", ""});
                    if (c.path("id").isString() && !c.path("id").asString().isEmpty()) acc[0] = c.path("id").asString();
                    JsonNode fn = c.path("function");
                    if (fn.path("name").isString()) acc[1] += fn.path("name").asString();
                    if (fn.path("arguments").isString()) acc[2] += fn.path("arguments").asString();
                }
            }
        }
        List<ToolCall> toolCalls = new ArrayList<>();
        calls.forEach((index, acc) -> {
            if (!acc[1].isBlank()) toolCalls.add(new ToolCall(acc[0] == null ? "call_" + index : acc[0], acc[1].strip(),
                    acc[2].isBlank() ? "{}" : acc[2]));
        });
        if (full.isEmpty() && toolCalls.isEmpty()) {
            throw new Unavailable("L'assistant n'a rien répondu. Reformulez votre question ou réessayez.");
        }
        return new Turn(full.toString(), toolCalls);
    }
}
