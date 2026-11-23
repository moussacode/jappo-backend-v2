package sn.jappo.auth.app;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** Vérifie un jeton d'identité Google (signature, audience = notre client OAuth, email vérifié). */
@Component
public class GoogleTokenVerifier {

    public record GoogleIdentity(String subject, String email, String firstName, String lastName) {
    }

    private final GoogleIdTokenVerifier verifier;

    public GoogleTokenVerifier(@Value("${app.google.client-id:}") String clientId) {
        this.verifier = clientId.isBlank() ? null
                : new GoogleIdTokenVerifier.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance())
                .setAudience(List.of(clientId))
                .build();
    }

    public boolean isEnabled() {
        return verifier != null;
    }

    public Optional<GoogleIdentity> verify(String idToken) {
        if (verifier == null) return Optional.empty();
        try {
            GoogleIdToken token = verifier.verify(idToken);
            if (token == null || !Boolean.TRUE.equals(token.getPayload().getEmailVerified())) return Optional.empty();
            GoogleIdToken.Payload p = token.getPayload();
            return Optional.of(new GoogleIdentity(p.getSubject(), p.getEmail(),
                    String.valueOf(p.getOrDefault("given_name", "")), String.valueOf(p.getOrDefault("family_name", ""))));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
