package sn.jappo.resource.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.file.app.FileService;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.resource.domain.Resource;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.web.PageResponse;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bibliothèque de ressources (docs/api.md, § 8.7). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/resources")
public class ResourceController {

    private static final Map<String, String> SORTS = Map.of("title", "title", "createdAt", "createdAt");

    public record CreateRequest(@Size(max = 200) String title, @Size(max = 5000) String description, UUID fileId,
                                @Size(max = 2048) String url) {
    }

    public record UpdateRequest(@Size(max = 200) String title, @Size(max = 5000) String description, @Size(max = 2048) String url) {
    }

    public record ResourceResponse(UUID id, String title, String description, Resource.Kind kind, String url, String fileName,
                                   String contentType, Long sizeBytes, boolean archived, long usage, Instant createdAt) {
        static ResourceResponse of(ResourceService.View v) {
            Resource r = v.resource();
            return new ResourceResponse(r.getId(), r.getTitle(), r.getDescription(), r.getKind(), r.getUrl(),
                    v.file() == null ? null : v.file().getOriginalName(), v.file() == null ? null : v.file().getContentType(),
                    v.file() == null ? null : v.file().getSizeBytes(), r.isArchived(), v.usage(), r.getCreatedAt());
        }
    }

    private final ResourceService service;

    public ResourceController(ResourceService service) {
        this.service = service;
    }

    @Operation(summary = "Bibliothèque", description = "Filtres `q` (titre et description, sans casse), `kind` (`FILE`, `LINK`), "
            + "`archived` ; tri `title`, `createdAt` (défaut : les plus récentes). `usage` : nombre d'activités où la ressource sert.")
    @Authorize(Action.RESOURCE_MANAGE)
    @GetMapping
    public PageResponse<ResourceResponse> list(@PathVariable UUID orgId,
                                               @RequestParam(required = false) String q,
                                               @RequestParam(required = false) Resource.Kind kind,
                                               @RequestParam(defaultValue = "false") boolean archived,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size,
                                               @RequestParam(required = false) List<String> sort) {
        var pageable = PageResponse.pageable(page, size, sort, SORTS, Sort.by(Sort.Order.desc("createdAt")));
        return PageResponse.of(service.list(q, kind, archived, pageable), ResourceResponse::of);
    }

    @Operation(summary = "Ajouter une ressource", description = "Un fichier déjà téléversé (`fileId`, POST /files) ou un lien (`url`, "
            + "http ou https). Sans titre : le nom du fichier, ou le site du lien.")
    @Authorize(Action.RESOURCE_MANAGE)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResourceResponse create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest body) {
        return ResourceResponse.of(service.create(CurrentMember.require(), body.title(), body.description(), body.fileId(), body.url()));
    }

    @Operation(summary = "Une ressource")
    @Authorize(Action.RESOURCE_MANAGE)
    @GetMapping("/{resourceId}")
    public ResourceResponse get(@PathVariable UUID orgId, @PathVariable UUID resourceId) {
        return ResourceResponse.of(service.get(resourceId));
    }

    @Operation(summary = "Modifier une ressource", description = "Titre, description ; pour un lien, son adresse.")
    @Authorize(Action.RESOURCE_MANAGE)
    @PatchMapping("/{resourceId}")
    public ResourceResponse update(@PathVariable UUID orgId, @PathVariable UUID resourceId, @Valid @RequestBody UpdateRequest body) {
        return ResourceResponse.of(service.update(resourceId, body.title(), body.description(), body.url()));
    }

    @Operation(summary = "Archiver", description = "Elle n'est plus proposée ; elle reste visible là où elle est jointe.")
    @Authorize(Action.RESOURCE_MANAGE)
    @PostMapping("/{resourceId}/archive")
    public ResourceResponse archive(@PathVariable UUID orgId, @PathVariable UUID resourceId) {
        return ResourceResponse.of(service.archive(resourceId, true));
    }

    @Operation(summary = "Désarchiver")
    @Authorize(Action.RESOURCE_MANAGE)
    @PostMapping("/{resourceId}/unarchive")
    public ResourceResponse unarchive(@PathVariable UUID orgId, @PathVariable UUID resourceId) {
        return ResourceResponse.of(service.archive(resourceId, false));
    }

    @Operation(summary = "Supprimer", description = "Seulement une ressource jamais jointe ; sinon 409 `HAS_HISTORY`.")
    @Authorize(Action.RESOURCE_MANAGE)
    @DeleteMapping("/{resourceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID resourceId) {
        service.delete(resourceId);
    }

    @Operation(summary = "Télécharger le fichier", description = "L'équipe ; un entrepreneur, si la ressource est jointe à une "
            + "activité de la cohorte d'un de ses projets (sinon 404).")
    @Authorize(Action.RESOURCE_VIEW)
    @GetMapping("/{resourceId}/file")
    public ResponseEntity<InputStreamResource> file(@PathVariable UUID orgId, @PathVariable UUID resourceId) {
        FileService.Download download = service.download(CurrentMember.require(), resourceId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.file().getContentType()))
                .contentLength(download.file().getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.file().getOriginalName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(new InputStreamResource(download.content()));
    }
}
