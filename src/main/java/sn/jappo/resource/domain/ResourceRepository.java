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

    /** Nombre d'activités (programmes et cohortes, hors supprimées) auxquelles chaque ressource est jointe. */
    @Query("""
            select ar.resourceId, count(a) from sn.jappo.program.domain.Activity a join a.resources ar
            where a.deletedAt is null and ar.resourceId in :ids group by ar.resourceId
            """)
    List<Object[]> programUsage(Collection<UUID> ids);

    @Query("""
            select ar.resourceId, count(a) from sn.jappo.cohort.domain.CohortActivity a join a.resources ar
            where a.deletedAt is null and ar.resourceId in :ids group by ar.resourceId
            """)
    List<Object[]> cohortUsage(Collection<UUID> ids);

    /** Jointe un jour, même à une activité supprimée depuis : elle a une histoire, on l'archive. */
    @Query("""
            select count(a) > 0 from sn.jappo.program.domain.Activity a join a.resources ar where ar.resourceId = :id
            """)
    boolean everAttachedToProgram(UUID id);

    @Query("""
            select count(a) > 0 from sn.jappo.cohort.domain.CohortActivity a join a.resources ar where ar.resourceId = :id
            """)
    boolean everAttachedToCohort(UUID id);

    /**
     * L'entrepreneur voit une ressource jointe à une activité de la cohorte d'un de ses projets
     * (activité commune, ou propre à ce projet).
     */
    @Query("""
            select count(ca) > 0 from sn.jappo.cohort.domain.CohortActivity ca join ca.resources ar,
                 sn.jappo.cohort.domain.Enrollment e, sn.jappo.cohort.domain.Project p join p.holders h
            where ar.resourceId = :resourceId and ca.deletedAt is null
              and e.cohortId = ca.cohortId and (ca.enrollmentId is null or ca.enrollmentId = e.id)
              and p.id = e.projectId and h.memberId = :memberId
            """)
    boolean visibleToHolder(UUID resourceId, UUID memberId);

    /** Ressources reçues : jointes aux activités (vivantes) de ces cohortes, avec l'activité qui les porte. */
    @Query("""
            select ca, ar.resourceId from sn.jappo.cohort.domain.CohortActivity ca join ca.resources ar
            where ca.deletedAt is null and ca.cohortId in :cohortIds
            """)
    List<Object[]> attachedInCohorts(Collection<UUID> cohortIds);

    /** Ressources personnelles : les siennes, et celles que des co-porteurs partagent avec ses projets. */
    @Query("""
            select r from Resource r
            where r.ownerMemberId = :memberId or (r.projectId in :projectIds and r.ownerMemberId <> :memberId)
            order by r.createdAt desc
            """)
    List<Resource> personal(UUID memberId, Collection<UUID> projectIds);
}
