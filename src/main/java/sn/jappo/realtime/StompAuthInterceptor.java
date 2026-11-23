package sn.jappo.realtime;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;
import sn.jappo.shared.security.AccessTokenAuthenticator;
import sn.jappo.shared.security.AuthUser;

import java.security.Principal;
import java.util.List;

/**
 * Sécurité du WebSocket :
 * - CONNECT : jeton d'accès obligatoire (en-tête STOMP Authorization), vérifié comme pour l'API ;
 * - SUBSCRIBE : seulement /user/queue/events (la file personnelle) ;
 * - SEND : refusé (aucune action par le WebSocket).
 */
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

    static final String EVENTS_DESTINATION = "/user/queue/events";

    private final AccessTokenAuthenticator authenticator;

    public StompAuthInterceptor(AccessTokenAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) return message;
        StompCommand command = accessor.getCommand();
        switch (command) {
            case CONNECT -> {
                String header = accessor.getFirstNativeHeader("Authorization");
                AuthUser user = header != null && header.startsWith("Bearer ")
                        ? authenticator.authenticate(header.substring(7)).orElse(null) : null;
                if (user == null) throw new MessageDeliveryException("Connexion refusée : jeton absent ou invalide.");
                accessor.setUser(new UsernamePasswordAuthenticationToken(new UserPrincipal(user), null, List.of()));
            }
            case SUBSCRIBE -> {
                if (accessor.getUser() == null || !EVENTS_DESTINATION.equals(accessor.getDestination())) {
                    throw new MessageDeliveryException("Abonnement refusé.");
                }
            }
            case SEND -> throw new MessageDeliveryException("Envoi refusé.");
            default -> { }
        }
        return message;
    }

    /** Le nom du principal est l'identifiant du compte : c'est lui qui adresse /user/{id}/queue/events. */
    record UserPrincipal(AuthUser user) implements Principal {
        @Override
        public String getName() {
            return user.id().toString();
        }
    }
}
