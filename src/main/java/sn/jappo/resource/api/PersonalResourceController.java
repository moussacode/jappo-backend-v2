package sn.jappo.resource.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.domain.Project;
import sn.jappo.resource.app.PersonalResourceService;
import sn.jappo.resource.app.ResourceRef;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Page Ressources de l'entrepreneur : reçues et personnelles (docs/api.md, § 8.7). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/my-resources")
public class PersonalResourceController {

    public record ProjectRef(UUID id, String name) {
        static ProjectRef of(Project p) {
            return p == null ? null : new ProjectRef(p.getId(), p.getName());
        }
    }

    public record ReceivedResponse(ResourceRef resource, ProjectRef project, UUID stepId, String stepTitle, int stepPosition,
                                   UUID activityId, String activityTitle) {
    }

    public record OwnerRef(UUID memberId, String firstName, String lastName) {
    }

    public record PersonalResponse(ResourceRef resource, OwnerRef owner, boolean mine, ProjectRef sharedWith, Instant createdAt) {
        static PersonalResponse of(PersonalResourceService.Personal p) {
            return new PersonalResponse(p.resource(),
                    p.owner() == null ? null : new OwnerRef(p.owner().memberId(), p.owner().firstName(), p.owner().lastName()),
                    p.mine(), ProjectRef.of(p.sharedWith()), p.entity().getCreatedAt());
        }
    }

    public record LibraryResponse(List<ProjectRef> projects, List<ReceivedResponse> received, List<PersonalResponse> personal) {
    }

    public record CreateRequest(@Size(max = 200) String title, @Size(max = 5000) String description, UUID fileId,
                                @Size(max = 2048) String url, UUID projectId) {
    }

    public record UpdateRequest(@Size(max = 200) String title, @Size(max = 5000) String description, @Size(max = 2048) String url,
                                UUID projectId) {
    }

    private final PersonalResourceService service;

    public PersonalResourceController(PersonalResourceService service) {
        this.service = service;
    }

    @Operation(summary = "Mes ressources", description = "`received` : ressources jointes aux activités de ses projets (participation la "
            + "plus récente), avec leur étape et leur activité. `personal` : les siennes et celles que des co-porteurs partagent "
            + "avec ses projets.")
    @Authorize(Action.PERSONAL_RESOURCES)
    @GetMapping
    public LibraryResponse mine(@PathVariable UUID orgId) {
        var library = service.mine(CurrentMember.require());
        return new LibraryResponse(
                library.projects().stream().map(ProjectRef::of).toList(),
                library.received().stream().map(r -> new ReceivedResponse(r.resource(), ProjectRef.of(r.project()),
                        r.step() == null ? null : r.step().getId(), r.step() == null ? null : r.step().getTitle(),
                        r.step() == null ? 0 : r.step().getPosition(), r.activity().getId(), r.activity().getTitle())).toList(),
                library.personal().stream().map(PersonalResponse::of).toList());
    }

    @Operation(summary = "Ajouter une ressource à soi", description = "Un lien ou un fichier téléversé ; privée, ou partagée avec les "
            + "porteurs d'un projet que l'on porte (`projectId`).")
    @Authorize(Action.PERSONAL_RESOURCES)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PersonalResponse create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest body) {
        return PersonalResponse.of(service.create(CurrentMember.require(), body.title(), body.description(), body.fileId(), body.url(),
                body.projectId()));
    }

    @Operation(summary = "Modifier une de ses ressources", description = "État complet : titre, description, adresse d'un lien, "
            + "partage (`projectId` nul : privée). L'auteur seulement.")
    @Authorize(Action.PERSONAL_RESOURCES)
    @PatchMapping("/{resourceId}")
    public PersonalResponse update(@PathVariable UUID orgId, @PathVariable UUID resourceId, @Valid @RequestBody UpdateRequest body) {
        return PersonalResponse.of(service.update(CurrentMember.require(), resourceId, body.title(), body.description(), body.url(),
                body.projectId()));
    }

    @Operation(summary = "Supprimer une de ses ressources")
    @Authorize(Action.PERSONAL_RESOURCES)
    @DeleteMapping("/{resourceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID resourceId) {
        service.delete(CurrentMember.require(), resourceId);
    }
}
