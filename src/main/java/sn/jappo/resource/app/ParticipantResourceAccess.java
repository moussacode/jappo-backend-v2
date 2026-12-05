package sn.jappo.resource.app;

import java.util.UUID;

/**
 * Ce qu'un entrepreneur a le droit de voir, selon son parcours : fourni par le module cohort
 * (inversion de dépendance, la bibliothèque ne connaît ni projets ni cohortes).
 */
public interface ParticipantResourceAccess {

    /** Ce membre porte ce projet. */
    boolean holdsProject(UUID memberId, UUID projectId);

    /** Ressource jointe à une activité de la cohorte d'un de ses projets. */
    boolean receivedThroughActivity(UUID resourceId, UUID memberId);
}
