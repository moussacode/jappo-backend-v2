package sn.jappo.program.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Dépôts du module Programmes, tous filtrés par la structure active (@TenantId). */
public final class ProgramRepositories {

    private ProgramRepositories() {
    }

    public interface ProgramRepository extends JpaRepository<Program, UUID> {
        List<Program> findAllByDeletedAtIsNull();
    }

    public interface StepRepository extends JpaRepository<Step, UUID> {
        List<Step> findAllByProgramIdAndDeletedAtIsNullOrderByPosition(UUID programId);

        List<Step> findAllByProgramIdInAndDeletedAtIsNull(Collection<UUID> programIds);
    }

    public interface ActivityRepository extends JpaRepository<Activity, UUID> {
        List<Activity> findAllByStepIdAndDeletedAtIsNullOrderByPosition(UUID stepId);

        List<Activity> findAllByStepIdInAndDeletedAtIsNullOrderByPosition(Collection<UUID> stepIds);

        /** Nombre d'activités (hors supprimées) auxquelles chaque ressource est jointe. */
        @Query("""
                select ar.resourceId, count(a) from Activity a join a.resources ar
                where a.deletedAt is null and ar.resourceId in :ids group by ar.resourceId
                """)
        List<Object[]> resourceUsage(Collection<UUID> ids);

        /** Ressource jointe un jour, même à une activité supprimée depuis. */
        @Query("select count(a) > 0 from Activity a join a.resources ar where ar.resourceId = :id")
        boolean everAttached(UUID id);
    }
}
