package sn.jappo.deliverable.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import sn.jappo.cohort.domain.DeliverableStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Dépôts du module Livrables, filtrés par la structure active (@TenantId). */
public final class DeliverableRepositories {

    private DeliverableRepositories() {
    }

    public interface DeliverableRepository extends JpaRepository<Deliverable, UUID> {
        Optional<Deliverable> findByEnrollmentIdAndCohortActivityId(UUID enrollmentId, UUID cohortActivityId);

        List<Deliverable> findAllByEnrollmentIdIn(Collection<UUID> enrollmentIds);

        List<Deliverable> findAllByCohortIdAndStatus(UUID cohortId, DeliverableStatus status);
    }

    public interface VersionRepository extends JpaRepository<DeliverableVersion, UUID> {
        /** Versions rendues, de la première à la dernière. */
        List<DeliverableVersion> findAllByDeliverableIdAndNumberIsNotNullOrderByNumber(UUID deliverableId);

        List<DeliverableVersion> findAllByDeliverableIdInAndNumberIsNotNull(Collection<UUID> deliverableIds);

        Optional<DeliverableVersion> findByDeliverableIdAndNumber(UUID deliverableId, Integer number);

        Optional<DeliverableVersion> findByDeliverableIdAndNumberIsNull(UUID deliverableId);

        Optional<DeliverableVersion> findByDeliverableIdAndSubmissionKey(UUID deliverableId, String submissionKey);

        @Query("select coalesce(max(v.number), 0) from DeliverableVersion v where v.deliverableId = :deliverableId")
        int lastNumber(UUID deliverableId);
    }

    public interface CommentRepository extends JpaRepository<DeliverableComment, UUID> {
        List<DeliverableComment> findAllByDeliverableIdOrderByCreatedAt(UUID deliverableId);

        List<DeliverableComment> findAllByDeliverableIdInAndKindIn(Collection<UUID> deliverableIds, Collection<DeliverableComment.Kind> kinds);
    }
}
