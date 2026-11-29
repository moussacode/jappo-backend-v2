package sn.jappo.meeting.app;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

/**
 * Jetons d'accès aux salles LiveKit (https://docs.livekit.io/home/get-started/authentication/) :
 * un JWT signé avec le secret de l'API, qui autorise une personne à entrer dans une seule salle.
 * LiveKit crée la salle à la première entrée ; aucun appel serveur n'est nécessaire.
 */
@Component
public class LiveKitTokens {

    public record Access(String url, String token) {
    }

    private final String url;
    private final String apiKey;
    private final SecretKey secret;

    public LiveKitTokens(@Value("${app.livekit.url:}") String url, @Value("${app.livekit.api-key:}") String apiKey,
                         @Value("${app.livekit.api-secret:}") String apiSecret) {
        this.url = url.strip();
        this.apiKey = apiKey.strip();
        this.secret = apiSecret.isBlank() ? null : Keys.hmacShaKeyFor(apiSecret.strip().getBytes(StandardCharsets.UTF_8));
    }

    public boolean configured() {
        return secret != null && !apiKey.isEmpty() && !url.isEmpty();
    }

    /**
     * @param identity identifiant stable de la personne dans la salle (son membre)
     * @param validity durée de validité du jeton (au-delà, il faut en redemander un pour revenir)
     */
    public Access issue(String room, UUID identity, String name, boolean host, Instant now, Duration validity) {
        Map<String, Object> video = Map.of(
                "room", room,
                "roomJoin", true,
                "canPublish", true,
                "canSubscribe", true,
                "canPublishData", true,
                "roomAdmin", host);
        String token = Jwts.builder()
                .issuer(apiKey)
                .subject(identity.toString())
                .id(UUID.randomUUID().toString())
                .claim("name", name)
                .claim("video", video)
                .claim("metadata", host ? "{\"host\":true}" : "{}")
                .notBefore(Date.from(now.minusSeconds(30)))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(validity)))
                .signWith(secret, Jwts.SIG.HS256)
                .compact();
        return new Access(url, token);
    }
}
