package sn.jappo.shared.ratelimit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import sn.jappo.shared.error.ApiException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limitation du nombre de requêtes par clé (IP, email, compte), en mémoire : une seule
 * instance de l'API tourne sur le VPS. Fenêtre fixe : au plus `limit` appels par `window`.
 */
@Component
public class RateLimiter {

    private record Window(Instant start, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Compte un appel ; lève 429 (avec Retry-After) si la limite est dépassée. */
    public void check(String key, int limit, Duration window) {
        Instant now = clock.instant();
        Window updated = windows.compute(key, (k, w) ->
                w == null || !now.isBefore(w.start().plus(window)) ? new Window(now, 1) : new Window(w.start(), w.count() + 1));
        if (updated.count() > limit) {
            throw ApiException.rateLimited(Duration.between(now, updated.start().plus(window)));
        }
    }

    /** Oublie une clé (connexion réussie, par exemple). */
    public void reset(String key) {
        windows.remove(key);
    }

    @Scheduled(fixedDelay = 600_000)
    void purge() {
        Instant limit = clock.instant().minus(Duration.ofHours(2));
        windows.entrySet().removeIf(e -> e.getValue().start().isBefore(limit));
    }
}
