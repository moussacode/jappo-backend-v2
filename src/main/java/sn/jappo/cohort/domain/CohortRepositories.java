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

        List<CohortActivity> findAllByCohortIdInAndDeletedAtIsNull(Collection<UUID> cohortIds);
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
