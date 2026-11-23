package sn.jappo.realtime;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import sn.jappo.shared.config.AppProperties;

/**
 * Temps réel (STOMP sur /ws). Une seule destination d'abonnement : /user/queue/events,
 * propre à la personne connectée. Pas de canal par structure ou par cohorte qu'on pourrait
 * deviner (faille S1 de l'audit). Voir docs/api.md, § 7.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final AppProperties properties;
    private final StompAuthInterceptor authInterceptor;

    public WebSocketConfig(AppProperties properties, StompAuthInterceptor authInterceptor) {
        this.properties = properties;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // WebSocket natif (sans SockJS) ; seule l'origine du front-end est acceptée.
        registry.addEndpoint("/ws").setAllowedOrigins(properties.frontendUrl());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/queue");
        registry.setUserDestinationPrefix("/user");
        // Aucune destination applicative : le client n'envoie rien au serveur par STOMP.
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authInterceptor);
    }
}
