package sn.jappo.resource.app;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.resource.domain.Resource;
import sn.jappo.resource.domain.ResourceRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Bibliothèque de ressources (docs/produit.md, § 6.11 ; docs/api.md, § 8.7) : fichiers et liens de
 * la structure, gérés par l'admin et les coachs, joints aux activités. Un entrepreneur ne voit que
 * les ressources jointes aux activités de ses projets.
 */
@Service
public class ResourceService {

    /** Une ressource de la bibliothèque, avec son fichier et le nombre d'activités où elle sert. */
    public record View(Resource resource, StoredFile file, long usage) {
    }

    private final ResourceRepository resources;
    private final StoredFile.Repository files;
    private final FileService fileService;
    private final List<ResourceUsage> usages;
    private final ParticipantResourceAccess participants;
    private final Clock clock;

    public ResourceService(ResourceRepository resources, StoredFile.Repository files, FileService fileService,
                           List<ResourceUsage> usages, ParticipantResourceAccess participants, Clock clock) {
        this.resources = resources;
        this.usages = usages;
        this.participants = participants;
        this.files = files;
        this.fileService = fileService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<View> list(String query, Resource.Kind kind, boolean archived, Pageable pageable) {
        String q = query == null || query.isBlank() ? null : "%" + query.strip().toLowerCase(Locale.ROOT) + "%";
        Page<Resource> page = resources.search(archived, kind, q, pageable);
        List<View> views = views(page.getContent());
        Map<UUID, View> byId = views.stream().collect(Collectors.toMap(v -> v.resource().getId(), Function.identity()));
        return page.map(r -> byId.get(r.getId()));
    }

    @Transactional(readOnly = true)
    public View get(UUID id) {
        return views(List.of(live(id))).getFirst();
    }

    /** Un fichier déjà téléversé par la personne, ou un lien (http ou https). */
    @Transactional
    public View create(CurrentMember current, String title, String description, UUID fileId, String url) {
        Resource resource = build(current, title, description, fileId, url);
        resources.saveAndFlush(resource);
        return get(resource.getId());
    }

    /** Nouvelle ressource (non enregistrée) : un fichier téléversé par la personne, ou un lien. */
    private Resource build(CurrentMember current, String title, String description, UUID fileId, String url) {
        if ((fileId == null) == (url == null || url.isBlank())) {
            throw ApiException.invalid("url", "FILE_OR_LINK", "Choisissez un fichier ou indiquez un lien.");
        }
        Resource resource;
        if (fileId != null) {
            StoredFile file = fileService.claim(current, fileId);
            resource = Resource.file(titleOr(title, withoutExtension(file.getOriginalName())), blankToNull(description), file.getId());
        } else {
            String link = checkUrl(url);
            resource = Resource.link(titleOr(title, URI.create(link).getHost()), blankToNull(description), link);
        }
        return resource;
    }

    @Transactional
    public View update(UUID id, String title, String description, String url) {
        Resource resource = live(id);
        if (title == null || title.isBlank()) throw ApiException.invalid("title", "REQUIRED", "Donnez un titre à la ressource.");
        resource.describe(title.strip(), blankToNull(description));
        if (url != null && resource.getKind() == Resource.Kind.LINK) resource.moveTo(checkUrl(url));
        resources.flush();
        return get(id);
    }

    @Transactional
    public View archive(UUID id, boolean archived) {
        Resource resource = live(id);
        if (archived && !resource.isArchived()) resource.archive(clock.instant());
        if (!archived) resource.unarchive();
        resources.flush();
        return get(id);
    }

    /** Seulement une ressource jamais jointe ; sinon on l'archive (elle reste visible là où elle sert). */
    @Transactional
    public void delete(UUID id) {
        Resource resource = live(id);
        if (usages.stream().anyMatch(u -> u.everAttached(id))) {
            throw ApiException.conflict("HAS_HISTORY", "Cette ressource est jointe à des activités : archivez-la plutôt.");
        }
        resources.delete(resource);
    }

    /** Fichier d'une ressource : l'équipe toujours ; un entrepreneur, s'il est joint à une de ses activités. */
    @Transactional(readOnly = true)
    public FileService.Download download(CurrentMember current, UUID id) {
        Resource resource = resources.findById(id).filter(r -> visible(current, r)).orElseThrow(ApiException::notFound);
        if (resource.getKind() != Resource.Kind.FILE) throw ApiException.notFound();
        return fileService.open(fileService.get(resource.getFileId()));
    }

    /** Cette personne peut voir cette ressource (et donc la partager dans une conversation). */
    @Transactional(readOnly = true)
    public boolean visibleTo(CurrentMember current, UUID id) {
        return resources.findById(id).map(r -> visible(current, r)).orElse(false);
    }

    /**
     * Personnelle : son auteur, ou les porteurs du projet avec lequel il la partage. De la
     * bibliothèque : l'équipe toujours ; un entrepreneur, si elle est jointe à une de ses activités.
     */
    private boolean visible(CurrentMember current, Resource r) {
        if (r.isPersonal()) {
            return r.getOwnerMemberId().equals(current.memberId())
                    || (r.getProjectId() != null && participants.holdsProject(current.memberId(), r.getProjectId()));
        }
        return !current.is(MemberRole.PARTICIPANT) || participants.receivedThroughActivity(r.getId(), current.memberId());
    }

    /** Vérifie que des ressources existent (pour les joindre à une activité). Les archivées déjà jointes restent permises. */
    @Transactional(readOnly = true)
    public void checkAttachable(Collection<UUID> ids, Collection<UUID> alreadyAttached) {
        if (ids.isEmpty()) return;
        Map<UUID, Resource> found = resources.findAllById(ids).stream().collect(Collectors.toMap(Resource::getId, Function.identity()));
        for (UUID id : ids) {
            Resource r = found.get(id);
            if (r == null || r.isPersonal()) throw ApiException.invalid("resourceIds", "UNKNOWN_RESOURCE", "Une des ressources est introuvable.");
            if (r.isArchived() && !alreadyAttached.contains(id)) {
                throw ApiException.invalid("resourceIds", "RESOURCE_ARCHIVED", "« " + r.getTitle() + " » est archivée : désarchivez-la pour la joindre.");
            }
        }
    }

    /** Ce qu'une activité montre de ses ressources jointes, par identifiant. */
    @Transactional(readOnly = true)
    public Map<UUID, ResourceRef> refs(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Resource> found = resources.findAllById(new HashSet<>(ids));
        Map<UUID, StoredFile> filesById = files.findAllById(found.stream().map(Resource::getFileId).filter(Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(StoredFile::getId, Function.identity()));
        Map<UUID, ResourceRef> refs = new HashMap<>();
        for (Resource r : found) refs.put(r.getId(), ResourceRef.of(r, filesById.get(r.getFileId())));
        return refs;
    }

    // ------------------------------------------------------------------ ressources personnelles

    /** Ressources personnelles : les siennes, et celles que des co-porteurs partagent avec ses projets. */
    @Transactional(readOnly = true)
    public List<Resource> personal(UUID memberId, Collection<UUID> projectIds) {
        return resources.personal(memberId, projectIds.isEmpty() ? Set.of(new UUID(0, 0)) : projectIds);
    }

    /**
     * Ajoute une ressource à soi, privée ou partagée avec les porteurs d'un projet. Que la personne
     * porte bien ce projet est vérifié par l'appelant (module cohort).
     */
    @Transactional
    public UUID createPersonal(CurrentMember current, String title, String description, UUID fileId, String url, UUID sharedWithProjectId) {
        Resource resource = build(current, title, description, fileId, url).ownedBy(current.memberId());
        resource.shareWith(sharedWithProjectId);
        resources.saveAndFlush(resource);
        return resource.getId();
    }

    /** Titre, description, adresse d'un lien, partage : l'auteur seulement. */
    @Transactional
    public void updatePersonal(CurrentMember current, UUID id, String title, String description, String url, UUID sharedWithProjectId) {
        Resource resource = owned(current, id);
        if (title == null || title.isBlank()) throw ApiException.invalid("title", "REQUIRED", "Donnez un titre à la ressource.");
        resource.describe(title.strip(), blankToNull(description));
        if (url != null && resource.getKind() == Resource.Kind.LINK) resource.moveTo(checkUrl(url));
        resource.shareWith(sharedWithProjectId);
        resources.flush();
    }

    @Transactional
    public void deletePersonal(CurrentMember current, UUID id) {
        resources.delete(owned(current, id));
    }

    private Resource owned(CurrentMember current, UUID id) {
        return resources.findById(id).filter(r -> current.memberId().equals(r.getOwnerMemberId())).orElseThrow(ApiException::notFound);
    }

    // ------------------------------------------------------------------ interne

    private List<View> views(List<Resource> list) {
        if (list.isEmpty()) return List.of();
        Set<UUID> ids = list.stream().map(Resource::getId).collect(Collectors.toSet());
        Map<UUID, Long> usage = new HashMap<>();
        for (ResourceUsage u : usages) u.liveUsage(ids).forEach((id, count) -> usage.merge(id, count, Long::sum));
        Map<UUID, StoredFile> filesById = files.findAllById(list.stream().map(Resource::getFileId).filter(Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(StoredFile::getId, Function.identity()));
        return list.stream().map(r -> new View(r, r.getFileId() == null ? null : filesById.get(r.getFileId()), usage.getOrDefault(r.getId(), 0L)))
                .toList();
    }

    /** Une ressource de la bibliothèque (jamais une ressource personnelle). */
    private Resource live(UUID id) {
        return resources.findById(id).filter(r -> !r.isPersonal()).orElseThrow(ApiException::notFound);
    }

    /** Lien absolu en http ou https seulement (jamais javascript:, data:…). */
    private static String checkUrl(String url) {
        String link = url == null ? "" : url.strip();
        if (!link.matches("(?i)^https?://.+")) link = "https://" + link;
        try {
            URI uri = new URI(link);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null || !uri.getHost().contains(".") || link.length() > 2048) {
                throw new URISyntaxException(link, "adresse");
            }
            return uri.toString();
        } catch (URISyntaxException e) {
            throw ApiException.invalid("url", "INVALID_URL", "Ce lien n'est pas une adresse web valide.");
        }
    }

    private static String titleOr(String title, String fallback) {
        String t = title == null || title.isBlank() ? fallback : title.strip();
        if (t == null || t.isBlank()) throw ApiException.invalid("title", "REQUIRED", "Donnez un titre à la ressource.");
        return t.length() > 200 ? t.substring(0, 200).strip() : t;
    }

    private static String withoutExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
