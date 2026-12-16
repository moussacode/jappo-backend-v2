package sn.jappo.chat.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.chat.app.ChatService.ChannelView;
import sn.jappo.chat.app.ChatService.MessageView;
import sn.jappo.chat.app.ChatService;
import sn.jappo.chat.domain.Channel;
import sn.jappo.cohort.app.People;
import sn.jappo.file.app.FileService;
import sn.jappo.resource.app.ResourceRef;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.jappo.shared.web.Items;

/** Messagerie (docs/api.md, § 8.13). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class ChatController {

    public record PersonRef(UUID memberId, String firstName, String lastName, MemberRole role, String projectName) {
        static PersonRef of(People.Person p, MemberRole role, String projectName) {
            return p == null ? null : new PersonRef(p.memberId(), p.firstName(), p.lastName(), role, projectName);
        }
    }

    public record Preview(String body, String author, Instant at, boolean attachment) {
    }

    public record ChannelResponse(UUID id, Channel.Kind kind, String title, String subtitle, UUID cohortId, UUID projectId,
                                  PersonRef other, long unread, Preview last, Instant lastMessageAt, boolean canManage) {
        static ChannelResponse of(ChannelView v) {
            Channel c = v.channel();
            Preview preview = v.last() == null ? null : new Preview(v.last().isDeleted() ? null : v.last().getBody(),
                    v.lastAuthor() == null ? null : v.lastAuthor().firstName(), v.last().getCreatedAt(),
                    v.last().getFileId() != null || v.last().getResourceId() != null);
            return new ChannelResponse(c.getId(), c.getKind(), v.title(), v.subtitle(), c.getCohortId(), c.getProjectId(),
                    PersonRef.of(v.other(), null, null), v.unread(), preview, c.getLastMessageAt(), v.canManage());
        }
    }

    public record FileRef(String name, String contentType, long sizeBytes) {
    }

    public record MessageResponse(UUID id, UUID channelId, PersonRef author, String body, Instant createdAt, Instant editedAt,
                                  boolean deleted, FileRef file, ResourceRef resource, boolean mine, boolean canDelete) {
        static MessageResponse of(MessageView v) {
            var m = v.message();
            return new MessageResponse(m.getId(), m.getChannelId(), PersonRef.of(v.author(), v.authorRole(), null), m.getBody(),
                    m.getCreatedAt(), m.getEditedAt(), m.isDeleted(),
                    v.file() == null ? null : new FileRef(v.file().getOriginalName(), v.file().getContentType(), v.file().getSizeBytes()),
                    v.resource(), v.mine(), v.canDelete());
        }
    }

    public record TopicRequest(@Size(min = 1, max = 80) String name, @Size(max = 500) String description, UUID cohortId) {
    }

    public record DirectRequest(@NotNull UUID memberId) {
    }

    public record MessageRequest(@Size(max = ChatService.MAX_BODY) String body, UUID fileId, UUID resourceId) {
    }

    public record EditRequest(@Size(max = ChatService.MAX_BODY) String body) {
    }

    private final ChatService chat;

    public ChatController(ChatService chat) {
        this.chat = chat;
    }

    @Operation(summary = "Mes canaux", description = "Ceux de ses cohortes et de ses projets (créés au besoin), les canaux thématiques "
            + "qui le concernent, ses conversations privées ; avec le nombre de non lus et le dernier message.")
    @Authorize(Action.CHAT)
    @GetMapping("/channels")
    public Items<ChannelResponse> channels(@PathVariable UUID orgId) {
        return new Items<>(chat.list(CurrentMember.require()).stream().map(ChannelResponse::of).toList());
    }

    @Operation(summary = "Un canal")
    @Authorize(Action.CHAT)
    @GetMapping("/channels/{channelId}")
    public ChannelResponse channel(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        return ChannelResponse.of(chat.get(CurrentMember.require(), channelId));
    }

    @Operation(summary = "Qui lit ce canal")
    @Authorize(Action.CHAT)
    @GetMapping("/channels/{channelId}/members")
    public Items<PersonRef> members(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        return new Items<>(chat.audience(CurrentMember.require(), channelId).stream()
                .map(p -> PersonRef.of(p.person(), p.role(), p.projectName())).toList());
    }

    @Operation(summary = "Créer un canal thématique", description = "L'admin : pour une cohorte, ou toute la structure (`cohortId` nul) ; "
            + "un coach : pour une de ses cohortes.")
    @Authorize(Action.CHAT_CHANNEL_CREATE)
    @PostMapping("/channels")
    @ResponseStatus(HttpStatus.CREATED)
    public ChannelResponse create(@PathVariable UUID orgId, @Valid @RequestBody TopicRequest body) {
        return ChannelResponse.of(chat.createTopic(CurrentMember.require(), body.name(), body.description(), body.cohortId()));
    }

    @Operation(summary = "Archiver un canal thématique", description = "L'admin, ou le coach qui l'a créé.")
    @Authorize(Action.CHAT_CHANNEL_CREATE)
    @PostMapping("/channels/{channelId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        chat.archive(CurrentMember.require(), channelId);
    }

    @Operation(summary = "Conversation privée", description = "Retrouvée, ou créée. L'équipe écrit à tout le monde ; un entrepreneur, "
            + "à l'équipe et aux entrepreneurs de ses cohortes.")
    @Authorize(Action.CHAT)
    @PostMapping("/channels/direct")
    public ChannelResponse direct(@PathVariable UUID orgId, @Valid @RequestBody DirectRequest body) {
        return ChannelResponse.of(chat.direct(CurrentMember.require(), body.memberId()));
    }

    @Operation(summary = "À qui écrire", description = "Personnes avec qui l'on peut ouvrir une conversation privée.")
    @Authorize(Action.CHAT)
    @GetMapping("/chat/contacts")
    public Items<PersonRef> contacts(@PathVariable UUID orgId) {
        return new Items<>(chat.contacts(CurrentMember.require()).stream()
                .map(p -> PersonRef.of(p.person(), p.role(), p.projectName())).toList());
    }

    @Operation(summary = "Marquer le canal comme lu")
    @Authorize(Action.CHAT)
    @PostMapping("/channels/{channelId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        chat.markRead(CurrentMember.require(), channelId);
    }

    @Operation(summary = "Messages", description = "Dans l'ordre chronologique : les `limit` derniers avant `before` (en remontant), "
            + "ou ceux créés, modifiés ou supprimés après `after` (rattrapage en temps réel).")
    @Authorize(Action.CHAT)
    @GetMapping("/channels/{channelId}/messages")
    public Items<MessageResponse> messages(@PathVariable UUID orgId, @PathVariable UUID channelId,
                                                       @RequestParam(required = false) Instant before,
                                                       @RequestParam(required = false) Instant after,
                                                       @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return new Items<>(chat.messages(CurrentMember.require(), channelId, before, after, Math.min(100, Math.max(1, limit)))
                .stream().map(MessageResponse::of).toList());
    }

    @Operation(summary = "Fichiers et ressources partagés", description = "Les plus récents d'abord.")
    @Authorize(Action.CHAT)
    @GetMapping("/channels/{channelId}/files")
    public Items<MessageResponse> files(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        return new Items<>(chat.shared(CurrentMember.require(), channelId).stream().map(MessageResponse::of).toList());
    }

    @Operation(summary = "Écrire", description = "Un texte (4 000 caractères au plus), et facultativement un fichier téléversé "
            + "(`fileId`) ou une ressource (`resourceId`) que l'on peut voir. L'audience est prévenue en temps réel (`chat.message`). "
            + "En-tête Idempotency-Key facultatif (64 caractères au plus) : la même clé renvoie le même message (envoi hors ligne).")
    @Authorize(Action.CHAT)
    @PostMapping("/channels/{channelId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse post(@PathVariable UUID orgId, @PathVariable UUID channelId, @Valid @RequestBody MessageRequest body,
                                @RequestHeader(value = "Idempotency-Key", required = false) String clientKey) {
        return MessageResponse.of(chat.post(CurrentMember.require(), channelId, body.body(), body.fileId(), body.resourceId(), clientKey));
    }

    @Operation(summary = "Modifier son message")
    @Authorize(Action.CHAT)
    @PatchMapping("/messages/{messageId}")
    public MessageResponse edit(@PathVariable UUID orgId, @PathVariable UUID messageId, @Valid @RequestBody EditRequest body) {
        return MessageResponse.of(chat.edit(CurrentMember.require(), messageId, body.body()));
    }

    @Operation(summary = "Supprimer un message", description = "Son auteur, ou l'admin. Le message reste à sa place, vidé.")
    @Authorize(Action.CHAT)
    @DeleteMapping("/messages/{messageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID messageId) {
        chat.delete(CurrentMember.require(), messageId);
    }

    @Operation(summary = "Fichier d'un message", description = "Le fichier joint, ou celui de la ressource partagée : pour l'audience du canal.")
    @Authorize(Action.CHAT)
    @GetMapping("/messages/{messageId}/file")
    public ResponseEntity<InputStreamResource> file(@PathVariable UUID orgId, @PathVariable UUID messageId) {
        FileService.Download download = chat.file(CurrentMember.require(), messageId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.file().getContentType()))
                .contentLength(download.file().getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.file().getOriginalName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(new InputStreamResource(download.content()));
    }
}
