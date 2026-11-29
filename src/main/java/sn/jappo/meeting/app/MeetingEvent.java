package sn.jappo.meeting.app;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Fait survenu sur une séance, publié dans la transaction de l'action. Le module Notifications
 * décide qui prévenir et comment.
 *
 * @param recipientIds    membres concernés (participants, et l'animateur si quelqu'un d'autre agit)
 * @param when            date et heure lisibles, dans le fuseau de la structure (« lundi 30 novembre à 10h00 »)
 * @param entrepreneurIds ceux d'entre eux qui sont entrepreneurs (leur lien mène à Mon parcours)
 */
public record MeetingEvent(Kind kind, UUID organizationId, UUID actorMemberId, UUID meetingId, String title,
                           Instant startsAt, String when, boolean online, String location, Set<UUID> recipientIds, Set<UUID> entrepreneurIds) {

    public enum Kind { SCHEDULED, UPDATED, CANCELLED }
}
