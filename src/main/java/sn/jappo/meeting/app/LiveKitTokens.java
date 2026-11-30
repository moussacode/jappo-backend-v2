package sn.jappo.meeting.app;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

    private static final Logger LOG = LoggerFactory.getLogger(LiveKitTokens.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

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
        return issue(room, identity.toString(), name, host ? "{\"host\":true}" : "{}", host, now, validity);
    }

    /** Une personne extérieure (identité « guest-… ») : jamais animatrice. */
    public Access issueGuest(String room, String identity, String name, Instant now, Duration validity) {
        return issue(room, identity, name, "{\"guest\":true}", false, now, validity);
    }

    private Access issue(String room, String identity, String name, String metadata, boolean host, Instant now, Duration validity) {
        Map<String, Object> video = Map.of(
                "room", room,
                "roomJoin", true,
                "canPublish", true,
                "canSubscribe", true,
                "canPublishData", true,
                "roomAdmin", host);
        String token = Jwts.builder()
                .issuer(apiKey)
                .subject(identity)
                .id(UUID.randomUUID().toString())
                .claim("name", name)
                .claim("video", video)
                .claim("metadata", metadata)
                .notBefore(Date.from(now.minusSeconds(30)))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(validity)))
                .signWith(secret, Jwts.SIG.HS256)
                .compact();
        return new Access(url, token);
    }

    /**
     * Fermer la salle pour tout le monde (« Terminer pour tous ») : API serveur de LiveKit
     * (RoomService.DeleteRoom). En tâche de fond ; un échec ne bloque rien (la salle se vide seule).
     */
    public void closeRoom(String room) {
        if (!configured() || room == null) return;
        String token = Jwts.builder()
                .issuer(apiKey)
                .subject("jappo-server")
                .claim("video", Map.of("roomCreate", true, "room", room))
                .issuedAt(new Date())
                .expiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(secret, Jwts.SIG.HS256)
                .compact();
        String base = url.replaceFirst("^ws", "http").replaceAll("/+$", "");
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/twirp/livekit.RoomService/DeleteRoom"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"room\":\"" + room.replace("\"", "") + "\"}"))
                .build();
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .exceptionally(error -> {
                    LOG.warn("Fermeture de la salle {} impossible : {}", room, error.getMessage());
                    return null;
                });
    }
}
