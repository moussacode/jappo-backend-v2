package sn.jappo.meeting.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Une personne extérieure à la structure dans une séance (intervenant, mentor, partenaire) : sans
 * compte JAPPO. Invitée par email, elle a un lien personnel et entre directement ; venue par le lien
 * de la séance, elle demande à entrer et quelqu'un de l'équipe l'admet (comme sur Google Meet).
 */
@Entity
@Table(name = "meeting_guest")
public class MeetingGuest extends TenantEntity {

    public enum Status { INVITED, WAITING, ADMITTED, REFUSED }

    @Column(name = "meeting_id", nullable = false, updatable = false)
    private UUID meetingId;

    @Column(length = 120)
    private String name;

    @Column(length = 254, updatable = false)
    private String email;

    @Column(name = "invite_hash", length = 64, updatable = false)
    private String inviteHash;

    @Column(name = "secret_hash", length = 64)
    private String secretHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "requested_at")
    private Instant requestedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "attended_at")
    private Instant attendedAt;

    protected MeetingGuest() {
    }

    /** Invitée par email : son lien personnel la laisse entrer. */
    public static MeetingGuest invited(UUID meetingId, String email, String inviteHash) {
        MeetingGuest guest = new MeetingGuest();
        guest.meetingId = meetingId;
        guest.email = email;
        guest.inviteHash = inviteHash;
        guest.status = Status.INVITED;
        return guest;
    }

    /** Venue par le lien de la séance : elle attend qu'on la fasse entrer. */
    public static MeetingGuest waiting(UUID meetingId, String name, String secretHash, Instant at) {
        MeetingGuest guest = new MeetingGuest();
        guest.meetingId = meetingId;
        guest.name = name;
        guest.secretHash = secretHash;
        guest.status = Status.WAITING;
        guest.requestedAt = at;
        return guest;
    }

    /** Arrivée par son lien personnel : son nom, et un secret pour suivre son entrée. */
    public void arrive(String name, String secretHash, Instant at) {
        this.name = name;
        this.secretHash = secretHash;
        if (requestedAt == null) requestedAt = at;
        if (status == Status.INVITED) {
            status = Status.ADMITTED;
            decidedAt = at;
        }
    }

    public void admit(UUID by, Instant at) {
        status = Status.ADMITTED;
        decidedBy = by;
        decidedAt = at;
    }

    public void refuse(UUID by, Instant at) {
        status = Status.REFUSED;
        decidedBy = by;
        decidedAt = at;
    }

    /** Première entrée dans la salle : vaut présence. */
    public void recordArrival(Instant at) {
        if (attendedAt == null) attendedAt = at;
    }

    /** L'identité dans la salle LiveKit : distincte de celle des membres. */
    public String identity() {
        return "guest-" + getId();
    }

    public UUID getMeetingId() { return meetingId; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getSecretHash() { return secretHash; }
    public Status getStatus() { return status; }
    public Instant getRequestedAt() { return requestedAt; }
    public Instant getAttendedAt() { return attendedAt; }
}
