package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.InquiryDtos.ClientConversationResponse;
import sn.jappo.coach.api.InquiryDtos.ClientThreadResponse;
import sn.jappo.coach.api.InquiryDtos.MessageRequest;
import sn.jappo.coach.api.InquiryDtos.StartRequest;
import sn.jappo.coach.api.InquiryDtos.Started;
import sn.jappo.coach.app.CoachInquiryService;
import sn.jappo.shared.security.CurrentUser;
import sn.jappo.shared.web.Items;

import java.util.UUID;

/** Mes échanges avec des coachs : toute personne connectée, sans espace (étape 45b). docs/api.md, § 8.21. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/coach-conversations")
public class ConversationController {

    private final CoachInquiryService inquiries;

    public ConversationController(CoachInquiryService inquiries) {
        this.inquiries = inquiries;
    }

    @Operation(summary = "Mes échanges avec des coachs", description = "Les plus récents d'abord.")
    @GetMapping
    public Items<ClientConversationResponse> mine() {
        return new Items<>(inquiries.mine(CurrentUser.require().id()).stream().map(ClientConversationResponse::of).toList());
    }

    @Operation(summary = "Écrire à un coach", description = "Depuis sa page publique ; continue l'échange s'il existe. "
            + "409 OWN_SPACE si c'est son propre espace ; 403 si le coach a bloqué l'échange.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Started start(@Valid @RequestBody StartRequest body) {
        return new Started(inquiries.start(CurrentUser.require().id(), body.coachSlug(), body.body()));
    }

    @Operation(summary = "Un échange et ses messages", description = "Le marque comme lu.")
    @GetMapping("/{id}")
    public ClientThreadResponse thread(@PathVariable UUID id) {
        return ClientThreadResponse.of(inquiries.thread(CurrentUser.require().id(), id));
    }

    @Operation(summary = "Répondre dans un échange", description = "En-tête Idempotency-Key facultatif (64 car.) : "
            + "un message renvoyé avec la même clé (file d'envoi hors ligne) n'est enregistré qu'une fois.")
    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@PathVariable UUID id, @Valid @RequestBody MessageRequest body,
                     @RequestHeader(value = "Idempotency-Key", required = false) String clientKey) {
        inquiries.send(CurrentUser.require().id(), id, body.body(), clientKey);
    }
}
