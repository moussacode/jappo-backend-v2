package sn.jappo.realtime;

import io.github.cdimascio.dotenv.Dotenv;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.security.JwtService;
import sn.jappo.support.TestConfig;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Faille S1 de l'audit : le WebSocket exige un jeton, et chacun ne reçoit que ses propres événements. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestConfig.class)
class WebSocketSecurityTest {

    static {
        Dotenv.configure().ignoreIfMissing().load().entries().stream()
                .filter(e -> !e.getKey().equals("SPRING_PROFILES_ACTIVE")) // jamais le profil dev pendant les tests
                .forEach(e -> { if (System.getProperty(e.getKey()) == null) System.setProperty(e.getKey(), e.getValue()); });
    }

    @LocalServerPort
    int port;
    @Autowired
    UserAccountRepository users;
    @Autowired
    JwtService jwt;
    @Autowired
    RealtimePublisher publisher;

    private UserAccount user(String name) {
        UserAccount u = new UserAccount(name + "-" + UUID.randomUUID() + "@jappo.test", name, "Test");
        u.setPasswordHash("x");
        return users.save(u);
    }

    private CompletableFuture<StompSession> connect(String token) {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new JacksonJsonMessageConverter());
        WebSocketHttpHeaders http = new WebSocketHttpHeaders();
        http.setOrigin("http://localhost:4200");
        StompHeaders stomp = new StompHeaders();
        if (token != null) stomp.add("Authorization", "Bearer " + token);
        return client.connectAsync("ws://localhost:" + port + "/ws", http, stomp, new StompSessionHandlerAdapter() { });
    }

    private static BlockingQueue<Map<?, ?>> subscribe(StompSession session, String destination) {
        BlockingQueue<Map<?, ?>> received = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<?, ?>) payload);
            }
        });
        return received;
    }

    @Test
    void connexion_sans_jeton_ou_avec_un_jeton_invalide_refusee() {
        assertThatThrownBy(() -> connect(null).get(5, TimeUnit.SECONDS)).isNotNull();
        assertThatThrownBy(() -> connect("jeton.invalide").get(5, TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void chacun_ne_recoit_que_ses_evenements_et_ne_peut_s_abonner_ailleurs() throws Exception {
        UserAccount alice = user("alice");
        UserAccount bob = user("bob");
        StompSession aliceSession = connect(jwt.issue(alice.getId(), alice.getTokenVersion())).get(5, TimeUnit.SECONDS);
        StompSession bobSession = connect(jwt.issue(bob.getId(), bob.getTokenVersion())).get(5, TimeUnit.SECONDS);
        BlockingQueue<Map<?, ?>> aliceEvents = subscribe(aliceSession, "/user/queue/events");
        BlockingQueue<Map<?, ?>> bobEvents = subscribe(bobSession, "/user/queue/events");
        Thread.sleep(300);

        UUID org = UUID.randomUUID();
        publisher.publish(List.of(alice.getId()), org, "notification.created", Map.of("titre", "Pour Alice"));
        Map<?, ?> event = aliceEvents.poll(5, TimeUnit.SECONDS);
        assertThat(event).isNotNull();
        assertThat(event.get("type")).isEqualTo("notification.created");
        assertThat(event.get("orgId")).isEqualTo(org.toString());
        assertThat(bobEvents.poll(1, TimeUnit.SECONDS)).isNull();

        // Abonnement à une autre destination : la session est fermée par le serveur
        StompSession intruder = connect(jwt.issue(bob.getId(), bob.getTokenVersion())).get(5, TimeUnit.SECONDS);
        subscribe(intruder, "/queue/events");
        Thread.sleep(500);
        assertThat(intruder.isConnected()).isFalse();
    }
}
