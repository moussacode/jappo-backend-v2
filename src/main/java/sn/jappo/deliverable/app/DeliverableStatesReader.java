package sn.jappo.deliverable.app;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.app.DeliverableStates;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.deliverable.domain.Deliverable;
import sn.jappo.deliverable.domain.DeliverableComment;
import sn.jappo.deliverable.domain.DeliverableRepositories.CommentRepository;
import sn.jappo.deliverable.domain.DeliverableRepositories.DeliverableRepository;
import sn.jappo.deliverable.domain.DeliverableRepositories.VersionRepository;
import sn.jappo.deliverable.domain.DeliverableVersion;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * État des livrables pour la progression (port DeliverableStates du module Cohortes). Trois
 * requêtes quel que soit le nombre de projets : livrables, versions rendues, décisions du coach.
 */
@Component
public class DeliverableStatesReader implements DeliverableStates {

    private final DeliverableRepository deliverables;
    private final VersionRepository versions;
    private final CommentRepository comments;

    public DeliverableStatesReader(DeliverableRepository deliverables, VersionRepository versions, CommentRepository comments) {
        this.deliverables = deliverables;
        this.versions = versions;
        this.comments = comments;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Map<UUID, State>> of(Collection<UUID> enrollmentIds) {
        if (enrollmentIds.isEmpty()) return Map.of();
        List<Deliverable> list = deliverables.findAllByEnrollmentIdIn(enrollmentIds);
        if (list.isEmpty()) return Map.of();
        List<UUID> ids = list.stream().map(Deliverable::getId).toList();
        Map<UUID, List<DeliverableVersion>> versionsOf = versions.findAllByDeliverableIdInAndNumberIsNotNull(ids).stream()
                .collect(Collectors.groupingBy(DeliverableVersion::getDeliverableId));
        Map<UUID, List<DeliverableComment>> decisionsOf = comments.findAllByDeliverableIdInAndKindIn(ids,
                        Set.of(DeliverableComment.Kind.APPROVED, DeliverableComment.Kind.CHANGES_REQUESTED, DeliverableComment.Kind.REOPENED))
                .stream().collect(Collectors.groupingBy(DeliverableComment::getDeliverableId));

        Map<UUID, Map<UUID, State>> result = new HashMap<>();
        for (Deliverable d : list) {
            List<DeliverableVersion> submitted = versionsOf.getOrDefault(d.getId(), List.of());
            Instant submittedAt = submitted.stream().map(DeliverableVersion::getSubmittedAt).max(Comparator.naturalOrder()).orElse(null);
            DeliverableComment lastDecision = decisionsOf.getOrDefault(d.getId(), List.of()).stream()
                    .max(Comparator.comparing(DeliverableComment::getCreatedAt)).orElse(null);
            Instant approvedAt = d.getStatus() == DeliverableStatus.APPROVED && lastDecision != null ? lastDecision.getCreatedAt() : null;
            var correctionDue = d.getStatus() == DeliverableStatus.CHANGES_REQUESTED && lastDecision != null
                    ? lastDecision.getCorrectionDueDate() : null;
            result.computeIfAbsent(d.getEnrollmentId(), k -> new HashMap<>())
                    .put(d.getCohortActivityId(), new State(d.getStatus(), approvedAt, correctionDue, submittedAt, submitted.size()));
        }
        return result;
    }
}
