package sn.jappo.organization.app;

import sn.jappo.shared.security.CurrentMember;

import java.util.UUID;

/**
 * Ce que le module Structure demande au module Cohortes, sans dépendre de lui :
 * - avant d'inviter un entrepreneur dans une cohorte, vérifier qu'elle existe, qu'elle n'est pas
 *   close, et qu'un coach n'invite que dans ses propres cohortes ;
 * - à l'acceptation d'une telle invitation, créer le projet et sa participation (docs/produit.md, § 5.1).
 * Les deux appels ont lieu dans la structure active, et le second dans la transaction de l'acceptation.
 */
public interface CohortEnrollmentPort {

    void checkCanInviteInto(CurrentMember inviter, UUID cohortId);

    /** Crée le projet (nom proposé, sinon « Projet de {prénom} ») et sa participation à la cohorte. */
    void enrollNewParticipant(UUID memberId, UUID cohortId, String proposedProjectName, String firstName);

    /** Co-porteur : ajoute l'entrepreneur aux porteurs du projet (invitation acceptée). */
    void addHolder(UUID memberId, UUID projectId);

    /** Nom du projet, pour l'invitation d'un co-porteur. */
    java.util.Optional<String> projectName(UUID projectId);
}
