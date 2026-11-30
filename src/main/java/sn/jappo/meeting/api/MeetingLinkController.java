package sn.jappo.meeting.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.meeting.app.MeetingGuestService;

import java.util.UUID;

/**
 * Le lien d'une séance (/r/{code}), ouvert sans compte : une personne extérieure demande à entrer,
 * ou entre directement avec son lien personnel reçu par email. docs/api.md, § 8.8.
 */
@Tag(name = "Séances")
@Validated
@RestController
@RequestMapping("/api/v1/meeting-links/{code}")
public class MeetingLinkController {

    public record AskRequest(@NotBlank @Size(max = 120) String name, @Size(max = 100) String invite) {
    }

    public record ProgressRequest(@NotBlank @Size(max = 100) String secret) {
    }

    private final MeetingGuestService guests;

    public MeetingLinkController(MeetingGuestService guests) {
        this.guests = guests;
    }

    @Operation(summary = "Une séance par son lien", description = "Public. Titre, horaires, structure, animateur ; `invited` si le "
            + "lien personnel `invite` est valable.")
    @GetMapping
    public MeetingGuestService.PublicInfo info(@PathVariable @Size(max = 20) String code,
                                               @RequestParam(required = false) @Size(max = 100) String invite) {
        return guests.info(code, invite);
    }

    @Operation(summary = "Demander à entrer", description = "Public. Avec `invite` (lien personnel) : admis d'office. Sinon, en "
            + "attente jusqu'à ce que l'animateur ou un coach présent fasse entrer. Le `secret` sert à suivre la demande.")
    @PostMapping("/requests")
    public ResponseEntity<MeetingGuestService.Request> ask(@PathVariable @Size(max = 20) String code, @Valid @RequestBody AskRequest body,
                                                           HttpServletRequest request) {
        return ResponseEntity.status(201).body(guests.ask(code, body.name(), body.invite(), request.getRemoteAddr()));
    }

    @Operation(summary = "Où en est la demande", description = "Public, avec le secret. `WAITING`, `REFUSED`, `CLOSED` (séance "
            + "terminée) ou `ADMITTED` ; admise et salle ouverte : `url` et `token` LiveKit.")
    @PostMapping("/requests/{requestId}/progress")
    public MeetingGuestService.Progress progress(@PathVariable @Size(max = 20) String code, @PathVariable UUID requestId,
                                                 @Valid @RequestBody ProgressRequest body) {
        return guests.progress(code, requestId, body.secret());
    }
}
