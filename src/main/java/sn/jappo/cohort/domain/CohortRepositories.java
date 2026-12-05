package sn.jappo.cohort.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Dépôts du module Cohortes, tous filtrés par la structure active (@TenantId). */
public final class CohortRepositories {

    private CohortRepositories() {
    }

    public interface CohortRepository extends JpaRepository<Cohort, UUID> {
        List<Cohort> findAllByProgramIdOrderByStartDateDesc(UUID programId);

        List<Cohort> findAllByOrderByStartDateDesc();

        long countByProgramId(UUID programId);

        /** Cohortes dont ce membre est coach. */
        @Query("select c from Cohort c join c.facilitators f where f.memberId = :memberId order by c.startDate desc")
        List<Cohort> findAllByFacilitator(UUID memberId);
    }

    public interface CohortStepRepository extends JpaRepository<CohortStep, UUID> {
        List<CohortStep> findAllByCohortIdOrderByPosition(UUID cohortId);

        List<CohortStep> findAllByCohortIdIn(Collection<UUID> cohortIds);
    }

    public interface CohortActivityRepository extends JpaRepository<CohortActivity, UUID> {
        List<CohortActivity> findAllByCohortIdAndDeletedAtIsNullOrderByPosition(UUID cohortId);

        List<CohortActivity> findAllByCohortStepIdAndDeletedAtIsNullOrderByPosition(UUID cohortStepId);

        List<CohortActivity> findAllByCohortIdInAndDeletedAtIsNull(Collection<UUID> cohortIds);

        /** Nombre d'activités (hors supprimées) auxquelles chaque ressource est jointe. */
        @Query("""
                select ar.resourceId, count(a) from CohortActivity a join a.resources ar
                where a.deletedAt is null and ar.resourceId in :ids group by ar.resourceId
                """)
        List<Object[]> resourceUsage(Collection<UUID> ids);

        /** Ressource jointe un jour, même à une activité supprimée depuis. */
        @Query("select count(a) > 0 from CohortActivity a join a.resources ar where ar.resourceId = :id")
        boolean everAttached(UUID id);

        /**
         * L'entrepreneur voit une ressource jointe à une activité de la cohorte d'un de ses projets
         * (activité commune, ou propre à ce projet).
         */
        @Query("""
                select count(ca) > 0 from CohortActivity ca join ca.resources ar, Enrollment e, Project p join p.holders h
                where ar.resourceId = :resourceId and ca.deletedAt is null
                  and e.cohortId = ca.cohortId and (ca.enrollmentId is null or ca.enrollmentId = e.id)
                  and p.id = e.projectId and h.memberId = :memberId
                """)
        boolean resourceVisibleToHolder(UUID resourceId, UUID memberId);

        /** Ressources reçues : jointes aux activités (vivantes) de ces cohortes, avec l'activité qui les porte. */
        @Query("""
                select ca, ar.resourceId from CohortActivity ca join ca.resources ar
                where ca.deletedAt is null and ca.cohortId in :cohortIds
                """)
        List<Object[]> attachedResources(Collection<UUID> cohortIds);
    }

    public interface ProjectRepository extends JpaRepository<Project, UUID> {
        /** Projets dont ce membre est porteur. */
        @Query("select p from Project p join p.holders h where h.memberId = :memberId")
        List<Project> findAllByHolder(UUID memberId);
    }

    public interface EnrollmentRepository extends JpaRepository<Enrollment, UUID> {
        List<Enrollment> findAllByCohortIdOrderByStartedAt(UUID cohortId);

        List<Enrollment> findAllByCohortIdIn(Collection<UUID> cohortIds);

        List<Enrollment> findAllByProjectIdInOrderByStartedAt(Collection<UUID> projectIds);

        long countByCohortId(UUID cohortId);
    }
}
