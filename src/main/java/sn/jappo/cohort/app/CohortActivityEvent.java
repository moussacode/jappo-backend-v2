package sn.jappo.cohort.app;

import java.util.Set;
import java.util.UUID;

/**
 * Une activité vient d'être ajoutée à une cohorte, pour tous ses projets ou pour un seul. Le module
 * Notifications prévient les porteurs concernés ; le module Cohortes ne connaît pas les notifications.
 *
 * @param projectName le projet visé par une activité ponctuelle ; null pour toute la cohorte
 */
public record CohortActivityEvent(UUID organizationId, UUID actorMemberId, UUID cohortId, UUID programId, UUID activityId,
                                  String activityTitle, String projectName, Set<UUID> holderIds) {
}
