package sn.jappo.program.domain;

import org.springframework.data.jpa.repository.JpaRepository;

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
    }
}
