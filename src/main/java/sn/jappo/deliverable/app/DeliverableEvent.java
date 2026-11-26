package sn.jappo.deliverable.app;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Fait survenu sur un livrable, publié dans la transaction de l'action. Le module Notifications
 * décide qui prévenir ; le module Livrables ne connaît pas les notifications.
 *
 * @param threadMemberIds membres ayant déjà écrit dans le fil (pour les messages)
 * @param excerpt         texte du message ou de la décision (peut être vide)
 */
public record DeliverableEvent(Kind kind, UUID organizationId, UUID actorMemberId, UUID enrollmentId, UUID activityId,
                               String activityTitle, UUID projectId, String projectName, UUID cohortId, UUID programId,
                               Set<UUID> holderIds, Set<UUID> facilitatorIds, Set<UUID> threadMemberIds,
                               Integer versionNumber, String excerpt, LocalDate correctionDueDate) {

    public enum Kind { SUBMITTED, CHANGES_REQUESTED, APPROVED, REOPENED, COMMENTED }
}
