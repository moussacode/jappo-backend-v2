package sn.jappo.notification.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * Types de notification (docs/api.md, § 7). Chacun a un code stable (stocké), un libellé pour les
 * préférences, à qui il s'adresse, et ses réglages par défaut. `grouped` : les emails rapprochés de
 * ce type partent ensemble (les messages d'un fil), pour ne pas inonder la boîte.
 */
public enum NotificationType {

    DELIVERABLE_SUBMITTED("deliverable.submitted", "Livrable rendu", "Un projet de vos cohortes rend un livrable.",
            Audience.STAFF, true, false),
    DELIVERABLE_CHANGES_REQUESTED("deliverable.changes_requested", "Correction demandée", "Votre coach demande une correction.",
            Audience.PARTICIPANT, true, false),
    DELIVERABLE_APPROVED("deliverable.approved", "Livrable validé", "Votre coach valide un livrable.",
            Audience.PARTICIPANT, true, false),
    DELIVERABLE_REOPENED("deliverable.reopened", "Livrable rouvert", "Un livrable validé est rouvert pour correction.",
            Audience.PARTICIPANT, true, false),
    DELIVERABLE_COMMENT("deliverable.comment_created", "Nouveau message", "Un message dans le fil d'un livrable que vous suivez.",
            Audience.ALL, true, true),
    ACTIVITY_ADDED("activity.added", "Nouvelle activité", "Votre coach ajoute une activité à votre parcours.",
            Audience.PARTICIPANT, true, false),
    INVITATION_ACCEPTED("invitation.accepted", "Invitation acceptée", "Une personne que vous avez invitée vous rejoint.",
            Audience.ALL, false, false),
    MEETING_SCHEDULED("meeting.scheduled", "Séance planifiée", "On vous invite à une séance.",
            Audience.ALL, true, false),
    MEETING_UPDATED("meeting.updated", "Séance modifiée", "L'horaire ou le lieu d'une de vos séances change.",
            Audience.ALL, true, false),
    MEETING_CANCELLED("meeting.cancelled", "Séance annulée", "Une de vos séances est annulée.",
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
    public String label() { return label; }
    public String description() { return description; }
    public Audience audience() { return audience; }
    public boolean emailByDefault() { return emailByDefault; }
    public boolean grouped() { return grouped; }
}
