package sn.jappo.helpdesk.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.helpdesk.api.HelpdeskDtos.CreateRequest;
import sn.jappo.helpdesk.api.HelpdeskDtos.Created;
import sn.jappo.helpdesk.api.HelpdeskDtos.GuestRequest;
import sn.jappo.helpdesk.api.HelpdeskDtos.MessageRequest;
import sn.jappo.helpdesk.api.HelpdeskDtos.Thread;
import sn.jappo.helpdesk.app.HelpdeskService;
import sn.jappo.helpdesk.app.HelpdeskService.NewRequest;
import sn.jappo.helpdesk.read.HelpdeskReads;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.AuthUser;
import sn.jappo.shared.security.CurrentUser;
import sn.jappo.shared.web.Items;

import java.util.UUID;

/** Demandes d'aide de la personne connectée, et formulaire sans compte. docs/api.md, § 8.12. */
@Tag(name = "Support")
@RestController
@RequestMapping("/api/v1/support")
public class HelpdeskController {

    private final HelpdeskService service;
    private final HelpdeskReads reads;

    public HelpdeskController(HelpdeskService service, HelpdeskReads reads) {
        this.service = service;
        this.reads = reads;
    }

    @Operation(summary = "Envoyer une demande d'aide")
    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@Valid @RequestBody CreateRequest body, HttpServletRequest http) {
        return new Created(service.create(CurrentUser.require(), new NewRequest(body.category(), body.subject(), body.description(),
                body.organizationId(), body.pageUrl(), http.getHeader(HttpHeaders.USER_AGENT))));
    }

    @Operation(summary = "Envoyer une demande sans compte (page de connexion)")
    @PostMapping("/contact")
    @ResponseStatus(HttpStatus.CREATED)
    public void contact(@Valid @RequestBody GuestRequest body, HttpServletRequest http) {
        service.createAsGuest(body.name(), body.email(), body.locale(),
                new NewRequest(body.category(), body.subject(), body.description(), null, null, http.getHeader(HttpHeaders.USER_AGENT)),
                http.getRemoteAddr());
    }

    @Operation(summary = "Mes demandes")
    @GetMapping("/requests")
    public Items<HelpdeskReads.RequestRow> mine() {
        return new Items<>(reads.mine(CurrentUser.require().id()));
    }

    @Operation(summary = "Une de mes demandes et son fil (sans les notes internes de l'équipe)")
    @GetMapping("/requests/{id}")
    public Thread thread(@PathVariable UUID id) {
        AuthUser user = CurrentUser.require();
        service.own(user, id);
        return new Thread(reads.request(id).orElseThrow(ApiException::notFound), reads.messages(id, false));
    }

    @Operation(summary = "Répondre à l'équipe")
    @PostMapping("/requests/{id}/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reply(@PathVariable UUID id, @Valid @RequestBody MessageRequest body) {
        service.reply(CurrentUser.require(), id, body.body());
    }

    @Operation(summary = "Indiquer que le problème est réglé")
    @PostMapping("/requests/{id}/resolve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolve(@PathVariable UUID id) {
        service.resolveOwn(CurrentUser.require(), id);
    }
}
