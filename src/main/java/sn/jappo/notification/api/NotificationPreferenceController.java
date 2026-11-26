package sn.jappo.notification.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.notification.app.NotificationService;
import sn.jappo.notification.domain.NotificationType;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentUser;

import java.util.List;
import java.util.Map;

/** Préférences de notification (docs/api.md, § 8.2) : propres au compte, valables dans toutes ses structures. */
@RestController
@RequestMapping("/api/v1/me/notification-preferences")
public class NotificationPreferenceController {

    public record PreferenceResponse(String type, String label, String description, NotificationType.Audience audience,
                                     boolean grouped, boolean inApp, boolean email) {
        static PreferenceResponse of(NotificationService.Preference p) {
            NotificationType t = p.type();
            return new PreferenceResponse(t.code(), t.label(), t.description(), t.audience(), t.grouped(), p.inApp(), p.email());
        }
    }

    public record PreferenceChange(@NotNull String type, boolean inApp, boolean email) {
    }

    public record UpdateRequest(@NotNull @Size(max = 50) List<@Valid PreferenceChange> items) {
    }

    private final NotificationService service;

    public NotificationPreferenceController(NotificationService service) {
        this.service = service;
    }

    @Operation(summary = "Mes préférences de notification", description = "Chaque type : dans JAPPO, par email.")
    @GetMapping
    public Map<String, List<PreferenceResponse>> get() {
        return respond(service.preferences(CurrentUser.require().id()));
    }

    @Operation(summary = "Enregistrer mes préférences de notification")
    @PutMapping
    public Map<String, List<PreferenceResponse>> update(@Valid @RequestBody UpdateRequest request) {
        List<NotificationService.Preference> changes = request.items().stream().map(c -> new NotificationService.Preference(
                NotificationType.fromCode(c.type()).orElseThrow(() -> ApiException.invalid("type", "UNKNOWN", "Type de notification inconnu.")),
                c.inApp(), c.email())).toList();
        return respond(service.updatePreferences(CurrentUser.require().id(), changes));
    }

    private static Map<String, List<PreferenceResponse>> respond(List<NotificationService.Preference> list) {
        return Map.of("items", list.stream().map(PreferenceResponse::of).toList());
    }
}
