package sn.jappo.notification.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.notification.app.NotificationService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** La cloche (docs/api.md, § 8.10) : chacun ne voit que ses notifications, dans la structure active. */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/notifications")
public class NotificationController {

    public record NotificationResponse(UUID id, String type, Map<String, Object> payload, Instant createdAt, boolean read) {
        static NotificationResponse of(NotificationService.View v) {
            return new NotificationResponse(v.notification().getId(), v.notification().getType(), v.payload(),
                    v.notification().getCreatedAt(), v.notification().isRead());
        }
    }

    public record PageResponse(List<NotificationResponse> items, long unreadCount, boolean hasMore) {
    }

    private final NotificationService service;

    public NotificationController(NotificationService service) {
        this.service = service;
    }

    @Operation(summary = "Mes notifications", description = "Les plus récentes d'abord ; `unread=true` pour les non lues ; `before` pour la page suivante.")
    @Authorize(Action.NOTIFICATION_VIEW)
    @GetMapping
    public PageResponse list(@PathVariable UUID orgId, @RequestParam(defaultValue = "false") boolean unread,
                             @RequestParam(required = false) Instant before, @RequestParam(defaultValue = "20") int limit) {
        NotificationService.Page page = service.list(CurrentMember.require(), unread, before, limit);
        return new PageResponse(page.items().stream().map(NotificationResponse::of).toList(), page.unreadCount(), page.hasMore());
    }

    @Operation(summary = "Nombre de notifications non lues")
    @Authorize(Action.NOTIFICATION_VIEW)
    @GetMapping("/unread-count")
    public Map<String, Long> unreadCount(@PathVariable UUID orgId) {
        return Map.of("unreadCount", service.unreadCount(CurrentMember.require()));
    }

    @Operation(summary = "Marquer comme lue")
    @Authorize(Action.NOTIFICATION_VIEW)
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID orgId, @PathVariable UUID id) {
        service.markRead(CurrentMember.require(), id);
    }

    @Operation(summary = "Tout marquer comme lu")
    @Authorize(Action.NOTIFICATION_VIEW)
    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readAll(@PathVariable UUID orgId) {
        service.markAllRead(CurrentMember.require());
    }
}
