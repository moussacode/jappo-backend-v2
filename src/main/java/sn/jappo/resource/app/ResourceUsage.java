package sn.jappo.resource.app;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Où servent les ressources : fourni par chaque module qui joint des ressources à ses activités
 * (programmes, cohortes). La bibliothèque additionne les réponses sans connaître ces modules.
 */
public interface ResourceUsage {

    /** Nombre d'activités vivantes auxquelles chaque ressource est jointe (absente : aucune). */
    Map<UUID, Long> liveUsage(Collection<UUID> resourceIds);

    /** Jointe un jour, même à une activité supprimée depuis : elle a une histoire. */
    boolean everAttached(UUID resourceId);
}
