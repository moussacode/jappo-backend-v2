package sn.jappo.support;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import sn.jappo.shared.mail.Mailer;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sn.jappo.assistant.app.AiProperties;

@TestConfiguration
public class TestConfig {

    /** Base de test vidée puis recréée par la migration V1 à chaque démarrage de contexte. */
    @Bean
    FlywayMigrationStrategy cleanMigrate() {
        return flyway -> {
            flyway.clean();
            flyway.migrate();
        };
    }

    @Bean
    @Primary
    RecordingMailer recordingMailer() {
        return new RecordingMailer();
    }

    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock(Instant.parse("2026-11-20T10:00:00Z"));
    }

    @Bean
    @Primary
    FakeLlm fakeLlm() {
        return new FakeLlm();
    }

    /**
     * Modèle de langage factice : répond en trois morceaux et garde la dernière demande (consignes,
     * contexte, question) pour que les tests vérifient ce que l'assistant a reçu.
     */
    public static class FakeLlm extends sn.jappo.assistant.app.LlmClient {
        public volatile java.util.List<Message> lastPrompt = java.util.List.of();

        public FakeLlm() {
            super(new AiProperties("http://llm.test", "test", "modele-test", false, null));
        }

        /** Appels d'outils à renvoyer au prochain tour (une fois), pour tester l'agent. */
        public volatile java.util.List<ToolCall> nextCalls = java.util.List.of();
        /** Ce que l'agent a reçu en retour de ses outils (résultats ou erreurs). */
        public final java.util.List<String> toolResults = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public Turn turn(java.util.List<Message> messages, java.util.List<tools.jackson.databind.node.ObjectNode> tools, double temperature,
                         java.util.function.Consumer<String> onDelta) {
            lastPrompt = java.util.List.copyOf(messages);
            messages.stream().filter(m -> "tool".equals(m.role())).forEach(m -> toolResults.add(m.content()));
            if (!nextCalls.isEmpty() && !tools.isEmpty()) {
                java.util.List<ToolCall> calls = nextCalls;
                nextCalls = java.util.List.of();
                return new Turn("", calls);
            }
            String[] parts = {"Bonjour, ", "voici une ", "réponse."};
            for (String part : parts) onDelta.accept(part);
            return new Turn(String.join("", parts), java.util.List.of());
        }
    }

    /** Emails capturés : permet de suivre les liens (vérification, invitation, réinitialisation). */
    public static class RecordingMailer implements Mailer {
        public record Mail(String to, String subject, String body) {
        }

        private final List<Mail> sent = new CopyOnWriteArrayList<>();

        @Override
        public void send(String to, String subject, String body) {
            sent.add(new Mail(to, subject, body));
        }

        public List<Mail> to(String email) {
            return sent.stream().filter(m -> m.to().equals(email)).toList();
        }

        /** Jeton du dernier lien envoyé à cette adresse, dont l'URL contient le chemin donné. */
        public String lastToken(String email, String pathMarker) {
            Pattern pattern = Pattern.compile(Pattern.quote(pathMarker) + "([A-Za-z0-9_-]{20,})");
            List<Mail> mails = to(email);
            for (int i = mails.size() - 1; i >= 0; i--) {
                Matcher m = pattern.matcher(mails.get(i).body());
                if (m.find()) return m.group(1);
            }
            throw new AssertionError("Aucun lien « " + pathMarker + " » envoyé à " + email);
        }
    }

    /** Horloge réglable (expirations). */
    public static class MutableClock extends Clock {
        private volatile Instant now;

        public MutableClock(Instant now) {
            this.now = now;
        }

        public void advance(java.time.Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
