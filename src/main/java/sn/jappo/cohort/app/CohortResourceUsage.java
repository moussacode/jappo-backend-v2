package sn.jappo.cohort.app;

import org.springframework.stereotype.Component;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.resource.app.ParticipantResourceAccess;
import sn.jappo.resource.app.ResourceUsage;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Les ressources dans les cohortes, pour la bibliothèque : où elles servent
 * (resource.app.ResourceUsage) et ce qu'un entrepreneur peut en voir (ParticipantResourceAccess).
 */
@Component
class CohortResourceUsage implements ResourceUsage, ParticipantResourceAccess {

    private final CohortActivityRepository activities;
    private final ProjectRepository projects;

    CohortResourceUsage(CohortActivityRepository activities, ProjectRepository projects) {
        this.activities = activities;
        this.projects = projects;
    }

    @Override
    public Map<UUID, Long> liveUsage(Collection<UUID> resourceIds) {
        Map<UUID, Long> usage = new HashMap<>();
        for (Object[] row : activities.resourceUsage(resourceIds)) usage.put((UUID) row[0], (Long) row[1]);
        return usage;
    }

    @Override
    public boolean everAttached(UUID resourceId) {
        return activities.everAttached(resourceId);
    }

    @Override
    public boolean holdsProject(UUID memberId, UUID projectId) {
        return projects.findById(projectId).map(p -> p.isHeldBy(memberId)).orElse(false);
    }

    @Override
    public boolean receivedThroughActivity(UUID resourceId, UUID memberId) {
        return activities.resourceVisibleToHolder(resourceId, memberId);
    }
}
