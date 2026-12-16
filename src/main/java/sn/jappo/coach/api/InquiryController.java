package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.InquiryDtos.BlockRequest;
import sn.jappo.coach.api.InquiryDtos.CoachConversationResponse;
import sn.jappo.coach.api.InquiryDtos.CoachThreadResponse;
import sn.jappo.coach.api.InquiryDtos.MessageRequest;
import sn.jappo.coach.api.InquiryDtos.Unread;
import sn.jappo.coach.app.CoachInquiryService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentUser;
import sn.jappo.shared.web.Items;

import java.util.UUID;

/** Demandes reçues par un coach, dans son espace (étape 45b). docs/api.md, § 8.21. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/inquiries")
public class InquiryController {

    private final CoachInquiryService inquiries;

    public InquiryController(CoachInquiryService inquiries) {
        this.inquiries = inquiries;
    }

    @Operation(summary = "Demandes reçues", description = "Admin d'un espace de coach ; les plus récentes d'abord.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping
    public Items<CoachConversationResponse> list(@PathVariable UUID orgId) {
        return new Items<>(inquiries.inbox().stream().map(CoachConversationResponse::of).toList());
    }

    @Operation(summary = "Nombre de demandes non lues")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping("/unread")
    public Unread unread(@PathVariable UUID orgId) {
        return new Unread(inquiries.unread());
    }

    @Operation(summary = "Une demande et ses messages", description = "La marque comme lue.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping("/{id}")
    public CoachThreadResponse thread(@PathVariable UUID orgId, @PathVariable UUID id) {
        return CoachThreadResponse.of(inquiries.coachThread(id));
    }

    @Operation(summary = "Répondre", description = "En-tête Idempotency-Key facultatif (64 car.) : "
            + "un message renvoyé avec la même clé (file d'envoi hors ligne) n'est enregistré qu'une fois.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody MessageRequest body,
                     @RequestHeader(value = "Idempotency-Key", required = false) String clientKey) {
        inquiries.coachSend(id, CurrentUser.require().id(), body.body(), clientKey);
    }

    @Operation(summary = "Bloquer ou débloquer", description = "Bloquée, la personne ne peut plus écrire.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PutMapping("/{id}/blocked")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody BlockRequest body) {
        inquiries.block(id, body.blocked());
    }
}
