package sn.jappo.realtime;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Envoie un événement temps réel à des personnes précises, sur leur file personnelle.
 * Chaque événement porte la structure : le front-end ignore ceux d'une autre structure.
 */
@Component
public class RealtimePublisher {

    public record Event(UUID orgId, String type, Map<String, Object> data) {
    }

    private final SimpMessagingTemplate messaging;

    public RealtimePublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public void publish(Collection<UUID> userIds, UUID orgId, String type, Map<String, Object> data) {
        Event event = new Event(orgId, type, data);
        userIds.forEach(id -> messaging.convertAndSendToUser(id.toString(), "/queue/events", event));
    }
}
