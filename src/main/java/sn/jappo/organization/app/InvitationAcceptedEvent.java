package sn.jappo.organization.app;

import sn.jappo.organization.domain.MemberRole;

import java.util.UUID;

/** Une invitation vient d'être acceptée (publié dans la transaction de l'acceptation). `projectId` : co-porteur. */
public record InvitationAcceptedEvent(UUID organizationId, UUID invitedByMemberId, UUID memberId, String firstName, String lastName,
                                      MemberRole role, UUID cohortId, UUID projectId) {
}
