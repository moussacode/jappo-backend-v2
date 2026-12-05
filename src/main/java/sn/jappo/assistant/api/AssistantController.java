package sn.jappo.assistant.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import sn.jappo.assistant.app.AssistantContext;
import sn.jappo.assistant.app.AssistantService;
import sn.jappo.assistant.app.LlmClient;
import sn.jappo.assistant.domain.AiConversation;
import sn.jappo.assistant.domain.AiMessage;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import sn.jappo.shared.web.Items;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Languages;

/** Assistant IA (docs/api.md, § 8.9). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class AssistantController {

    public record AskRequest(UUID conversationId, @NotBlank @Size(max = 4000) String message, AssistantService.Mode mode,
                             UUID enrollmentId, UUID projectId, UUID activityId, UUID cohortId) {
    }

    /** Ses conversations, et si l'assistant est disponible (clé configurée). */
    public record ConversationsResponse(List<ConversationResponse> items, boolean available) {
    }

    public record ConversationResponse(UUID id, String title, UUID enrollmentId, UUID activityId, UUID cohortId, Instant lastMessageAt) {
        static ConversationResponse of(AiConversation c) {
            return new ConversationResponse(c.getId(), c.getTitle(), c.getEnrollmentId(), c.getCohortActivityId(), c.getCohortId(),
                    c.getLastMessageAt());
        }
    }

    public record MessageResponse(UUID id, AiMessage.Role role, String content, Instant createdAt, List<AssistantService.ActionView> actions) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(AssistantController.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Une réponse en flux continu par fil léger : elles attendent surtout le modèle. */
    private static final ExecutorService STREAMS = Executors.newVirtualThreadPerTaskExecutor();

    private final AssistantService assistant;

    public AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @Operation(summary = "Poser une question", description = "Réponse en flux continu (text/event-stream) : `start` (conversation, "
            + "étiquette du contexte), des `delta` (morceaux de texte), des `action` (actions proposées, à confirmer), puis `done` ou `error`. Contexte facultatif : `enrollmentId` ou `projectId`, "
            + "`activityId` (activité de cohorte), `cohortId`. `mode` : CHAT, EXPLAIN, SUMMARY, FEEDBACK, SESSION (les deux derniers : "
            + "équipe seulement).")
    @Authorize(Action.ASSISTANT)
    @PostMapping(value = "/assistant/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@PathVariable UUID orgId, @Valid @RequestBody AskRequest body) {
        AssistantService.Prepared prepared = assistant.prepare(CurrentMember.require(), new AssistantService.Ask(body.conversationId(),
                body.message(), body.mode(), new AssistantContext.Subject(body.enrollmentId(), body.projectId(), body.activityId(), body.cohortId())));
        SseEmitter emitter = new SseEmitter(Duration.ofMinutes(3).toMillis());
        String language = Languages.current(); // le flux répond hors de la requête
        STREAMS.execute(() -> Languages.runIn(language, () -> {
            try {
                send(emitter, "start", Map.of("conversationId", prepared.conversationId(), "title", prepared.title(),
                        "label", prepared.label() == null ? "" : prepared.label()));
                UUID messageId = assistant.answer(prepared, delta -> send(emitter, "delta", Map.of("text", delta)),
                        action -> send(emitter, "action", action));
                send(emitter, "done", Map.of("conversationId", prepared.conversationId(), "messageId", messageId));
                emitter.complete();
            } catch (LlmClient.Unavailable e) {
                sendQuietly(emitter, "error", Map.of("message", e.message(language)));
                emitter.complete();
            } catch (UncheckedIOException e) {
                LOG.debug("Assistant : la personne a fermé la réponse en cours");
                emitter.complete();
            } catch (RuntimeException e) {
                LOG.error("Assistant : erreur inattendue", e);
                sendQuietly(emitter, "error", Map.of("message", Messages.in(language, "error.ai.unexpected")));
                emitter.complete();
            }
        }));
        return emitter;
    }

    @Operation(summary = "Mes conversations", description = "Les 30 plus récentes.")
    @Authorize(Action.ASSISTANT)
    @GetMapping("/assistant/conversations")
    public ConversationsResponse conversations(@PathVariable UUID orgId) {
        return new ConversationsResponse(assistant.conversations(CurrentMember.require()).stream().map(ConversationResponse::of).toList(),
                assistant.available());
    }

    @Operation(summary = "Les messages d'une conversation")
    @Authorize(Action.ASSISTANT)
    @GetMapping("/assistant/conversations/{conversationId}")
    public Items<MessageResponse> messages(@PathVariable UUID orgId, @PathVariable UUID conversationId) {
        return new Items<>(assistant.messages(CurrentMember.require(), conversationId).stream()
                .map(v -> new MessageResponse(v.message().getId(), v.message().getRole(), v.message().getContent(), v.message().getCreatedAt(),
                        v.actions())).toList());
    }

    @Operation(summary = "Confirmer une action proposée", description = "Elle s'exécute avec les droits normaux de la personne ; en cas "
            + "d'échec, le statut est FAILED avec la raison. Expirée ou déjà traitée : 409.")
    @Authorize(Action.ASSISTANT)
    @PostMapping("/assistant/actions/{actionId}/confirm")
    public AssistantService.ActionView confirm(@PathVariable UUID orgId, @PathVariable UUID actionId) {
        return assistant.confirm(CurrentMember.require(), actionId);
    }

    @Operation(summary = "Refuser une action proposée")
    @Authorize(Action.ASSISTANT)
    @PostMapping("/assistant/actions/{actionId}/reject")
    public AssistantService.ActionView reject(@PathVariable UUID orgId, @PathVariable UUID actionId) {
        return assistant.reject(CurrentMember.require(), actionId);
    }

    @Operation(summary = "Supprimer une conversation")
    @Authorize(Action.ASSISTANT)
    @DeleteMapping("/assistant/conversations/{conversationId}")
    public ResponseEntity<Void> delete(@PathVariable UUID orgId, @PathVariable UUID conversationId) {
        assistant.delete(CurrentMember.require(), conversationId);
        return ResponseEntity.noContent().build();
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(JSON.writeValueAsString(data), MediaType.TEXT_PLAIN));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sendQuietly(SseEmitter emitter, String event, Object data) {
        try {
            send(emitter, event, data);
        } catch (UncheckedIOException ignored) {
            // La personne est partie
        }
    }
}
