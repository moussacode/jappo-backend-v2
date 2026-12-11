package sn.jappo.helpdesk.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.helpdesk.domain.SupportRequest.Category;
import sn.jappo.helpdesk.domain.SupportRequest.Status;
import sn.jappo.helpdesk.read.HelpdeskReads;

import java.util.List;
import java.util.UUID;

/** Corps et réponses du support (docs/api.md, § 8.12). */
public final class HelpdeskDtos {

    private HelpdeskDtos() {
    }

    /** Demande d'une personne connectée ; la page et la structure ouvertes sont ajoutées par l'écran. */
    public record CreateRequest(@NotNull Category category, @NotBlank @Size(max = 200) String subject,
                                @NotBlank @Size(max = 5000) String description, UUID organizationId,
                                @Size(max = 500) String pageUrl) {
    }

    /** Demande sans compte (page de connexion). */
    public record GuestRequest(@NotBlank @Size(max = 160) String name, @NotBlank @Email @Size(max = 254) String email,
                               @NotNull Category category, @NotBlank @Size(max = 200) String subject,
                               @NotBlank @Size(max = 5000) String description, @Size(max = 10) String locale) {
    }

    public record MessageRequest(@NotBlank @Size(max = 5000) String body) {
    }

    public record StaffMessageRequest(@NotBlank @Size(max = 5000) String body, boolean internal) {
    }

    public record AssignRequest(UUID assigneeId) {
    }

    public record StatusRequest(@NotNull Status status) {
    }

    public record Created(UUID id) {
    }

    public record Thread(HelpdeskReads.RequestRow request, List<HelpdeskReads.MessageRow> messages) {
    }

    public record Count(long open) {
    }
}
