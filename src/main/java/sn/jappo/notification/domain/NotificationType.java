package sn.jappo.notification.domain;

import java.util.Arrays;
import java.util.Optional;
import sn.jappo.shared.i18n.Messages;

/**
 * Types de notification (docs/api.md, § 7). Chacun a un code stable (stocké), un libellé pour les
 * préférences, à qui il s'adresse, et ses réglages par défaut. `grouped` : les emails rapprochés de
 * ce type partent ensemble (les messages d'un fil), pour ne pas inonder la boîte.
 */
public enum NotificationType {

    DELIVERABLE_SUBMITTED("deliverable.submitted", "notify.type.deliverableSubmitted.label", "notify.type.deliverableSubmitted.description",
            Audience.STAFF, true, false),
    DELIVERABLE_CHANGES_REQUESTED("deliverable.changes_requested", "notify.type.changesRequested.label", "notify.type.changesRequested.description",
            Audience.PARTICIPANT, true, false),
    DELIVERABLE_APPROVED("deliverable.approved", "notify.type.deliverableApproved.label", "notify.type.deliverableApproved.description",
            Audience.PARTICIPANT, true, false),
    DELIVERABLE_REOPENED("deliverable.reopened", "notify.type.deliverableReopened.label", "notify.type.deliverableReopened.description",
            Audience.PARTICIPANT, true, false),
    DELIVERABLE_COMMENT("deliverable.comment_created", "notify.type.deliverableComment.label", "notify.type.deliverableComment.description",
            Audience.ALL, true, true),
    ACTIVITY_ADDED("activity.added", "notify.type.activityAdded.label", "notify.type.activityAdded.description",
            Audience.PARTICIPANT, true, false),
    INVITATION_ACCEPTED("invitation.accepted", "notify.type.invitationAccepted.label", "notify.type.invitationAccepted.description",
            Audience.ALL, false, false),
    MEETING_SCHEDULED("meeting.scheduled", "notify.type.meetingScheduled.label", "notify.type.meetingScheduled.description",
            Audience.ALL, true, false),
    MEETING_UPDATED("meeting.updated", "notify.type.meetingUpdated.label", "notify.type.meetingUpdated.description",
            Audience.ALL, true, false),
    MEETING_CANCELLED("meeting.cancelled", "notify.type.meetingCancelled.label", "notify.type.meetingCancelled.description",
            Audience.ALL, true, false);

    /** À qui s'adresse le type (pour présenter les préférences). */
    public enum Audience { STAFF, PARTICIPANT, ALL }

    private final String code;
    private final String label;
    private final String description;
    private final Audience audience;
    private final boolean emailByDefault;
    private final boolean grouped;

    NotificationType(String code, String label, String description, Audience audience, boolean emailByDefault, boolean grouped) {
        this.code = code;
        this.label = label;
        this.description = description;
        this.audience = audience;
        this.emailByDefault = emailByDefault;
        this.grouped = grouped;
    }

    public static Optional<NotificationType> fromCode(String code) {
        return Arrays.stream(values()).filter(t -> t.code.equals(code)).findFirst();
    }

    public String code() { return code; }
    /** Dans la langue de la requête. */
    public String label() { return Messages.t(label); }
    public String description() { return Messages.t(description); }
    public Audience audience() { return audience; }
    public boolean emailByDefault() { return emailByDefault; }
    public boolean grouped() { return grouped; }
}
