package sn.jappo.helpdesk.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.helpdesk.api.HelpdeskDtos.AssignRequest;
import sn.jappo.helpdesk.api.HelpdeskDtos.Count;
import sn.jappo.helpdesk.api.HelpdeskDtos.StaffMessageRequest;
import sn.jappo.helpdesk.api.HelpdeskDtos.StatusRequest;
import sn.jappo.helpdesk.api.HelpdeskDtos.Thread;
import sn.jappo.helpdesk.app.HelpdeskService;
import sn.jappo.helpdesk.read.HelpdeskReads;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentUser;
import sn.jappo.shared.web.Items;

import java.util.UUID;

/**
 * File du support dans la console. Droits : équipe de la plateforme (SecurityConfig, /api/v1/admin/**).
 * docs/api.md, § 8.12.
 */
@Tag(name = "Console de la plateforme")
@RestController
@RequestMapping("/api/v1/admin/support")
public class HelpdeskAdminController {

    private final HelpdeskService service;
    private final HelpdeskReads reads;

    public HelpdeskAdminController(HelpdeskService service, HelpdeskReads reads) {
        this.service = service;
        this.reads = reads;
    }

    @Operation(summary = "File des demandes", description = "Sans status : toutes sauf les réglées. mine=true : celles qui me sont attribuées.")
    @GetMapping
    public Items<HelpdeskReads.RequestRow> queue(@RequestParam(required = false) String status,
                                                 @RequestParam(defaultValue = "false") boolean mine,
                                                 @RequestParam(required = false) String q) {
        String code = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        return new Items<>(reads.queue(code, mine ? CurrentUser.require().id() : null, q));
    }

    @Operation(summary = "Nombre de demandes nouvelles")
    @GetMapping("/count")
    public Count count() {
        return new Count(reads.openCount());
    }

    @Operation(summary = "Une demande et tout son fil, notes internes comprises")
    @GetMapping("/{id}")
    public Thread thread(@PathVariable UUID id) {
        return new Thread(reads.request(id).orElseThrow(ApiException::notFound), reads.messages(id, true));
    }

    @Operation(summary = "Répondre, ou ajouter une note interne")
    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reply(@PathVariable UUID id, @Valid @RequestBody StaffMessageRequest body) {
        service.staffReply(CurrentUser.require(), id, body.body(), body.internal());
    }

    @Operation(summary = "Attribuer la demande (assigneeId null : personne)")
    @PutMapping("/{id}/assignee")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assign(@PathVariable UUID id, @Valid @RequestBody AssignRequest body) {
        service.assign(id, body.assigneeId());
    }

    @Operation(summary = "Changer l'état")
    @PutMapping("/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void status(@PathVariable UUID id, @Valid @RequestBody StatusRequest body) {
        service.changeStatus(id, body.status());
    }
}
