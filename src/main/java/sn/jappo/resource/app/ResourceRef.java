package sn.jappo.resource.app;

import sn.jappo.file.domain.StoredFile;
import sn.jappo.resource.domain.Resource;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Une ressource telle qu'une activité la montre : titre, lien ou fichier (nom, type, taille).
 * Le fichier se télécharge par GET /resources/{id}/file.
 */
public record ResourceRef(UUID id, String title, String description, Resource.Kind kind, String url, String fileName,
                          String contentType, Long sizeBytes, boolean archived) {

    static ResourceRef of(Resource r, StoredFile file) {
        return new ResourceRef(r.getId(), r.getTitle(), r.getDescription(), r.getKind(), r.getUrl(),
                file == null ? null : file.getOriginalName(), file == null ? null : file.getContentType(),
                file == null ? null : file.getSizeBytes(), r.isArchived());
    }

    /** Les ressources jointes, dans l'ordre alphabétique de leur titre. */
    public static List<ResourceRef> sorted(Collection<UUID> ids, Map<UUID, ResourceRef> refs) {
        return ids.stream().map(refs::get).filter(Objects::nonNull)
                .sorted(Comparator.comparing(ResourceRef::title, String.CASE_INSENSITIVE_ORDER)).toList();
    }
}
