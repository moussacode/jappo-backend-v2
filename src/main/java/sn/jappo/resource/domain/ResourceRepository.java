package sn.jappo.resource.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ResourceRepository extends JpaRepository<Resource, UUID> {

    /** Bibliothèque : archivées ou non, filtre par type, recherche dans le titre et la description. */
    @Query("""
            select r from Resource r
            where r.ownerMemberId is null
              and ((:archived = true and r.archivedAt is not null) or (:archived = false and r.archivedAt is null))
              and (:kind is null or r.kind = :kind)
              and (:q is null or lower(concat(r.title, ' ', coalesce(r.description, ''))) like :q)
            """)
    Page<Resource> search(boolean archived, Resource.Kind kind, String q, Pageable pageable);

    /** Ressources personnelles : les siennes, et celles que des co-porteurs partagent avec ses projets. */
    @Query("""
            select r from Resource r
            where r.ownerMemberId = :memberId or (r.projectId in :projectIds and r.ownerMemberId <> :memberId)
            order by r.createdAt desc
            """)
    List<Resource> personal(UUID memberId, Collection<UUID> projectIds);
}
