package sn.jappo.meeting.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Serveur de visio LiveKit (app.livekit.*). Si l'un des trois manque, les séances en ligne sont
 * indisponibles (sans empêcher le reste de l'application de fonctionner).
 */
@ConfigurationProperties(prefix = "app.livekit")
public record LiveKitProperties(String url, String apiKey, String apiSecret) {

    public LiveKitProperties {
        url = url == null ? "" : url.strip();
        apiKey = apiKey == null ? "" : apiKey.strip();
        apiSecret = apiSecret == null ? "" : apiSecret.strip();
    }
}
