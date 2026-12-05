package sn.jappo.program.app;

import org.springframework.stereotype.Component;
import sn.jappo.program.domain.ProgramRepositories.ActivityRepository;
import sn.jappo.resource.app.ResourceUsage;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Les ressources jointes aux activités des programmes (resource.app.ResourceUsage). */
@Component
class ProgramResourceUsage implements ResourceUsage {

    private final ActivityRepository activities;

    ProgramResourceUsage(ActivityRepository activities) {
        this.activities = activities;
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
}
