package sn.jappo.meeting.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.jappo.shared.domain.TenantEntity;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Séance : un rendez-vous en visio (salle LiveKit) ou en présentiel (un lieu), animé par un membre,
 * avec des participants (docs/produit.md, § 6.11). Son statut se calcule à partir des horaires, de
 * l'annulation et de la fin donnée par l'animateur ; il n'est pas stocké. Comme sur Google Meet, la
 * salle ne se ferme pas à l'heure prévue : on peut y rester, et y revenir, jusqu'à 3 heures après.
 */
@Entity
@Table(name = "meeting")
public class Meeting extends TenantEntity {

    public enum Mode { ONLINE, IN_PERSON }

    public enum Status { UPCOMING, LIVE, ENDED, CANCELLED }

    /**
     * Qui est invité : les personnes choisies, toute la cohorte (ses coachs et les porteurs de ses
     * projets en cours, y compris ceux qui la rejoignent ensuite), ou l'équipe du projet et ses coachs.
     */
    public enum Audience { INVITED, COHORT, PROJECT }

    /** Planifiée ; instantanée (« Démarrer maintenant ») ; lien pour plus tard (sans horaire, valable 30 jours). */
    public enum Kind { SCHEDULED, INSTANT, LINK }

    /** On entre dans la salle un peu avant le début, et on peut y rester un peu après la fin. */
    public static final Duration JOIN_MARGIN = Duration.ofMinutes(15);
    /** Dépassement permis : la salle reste ouverte jusqu'à 3 heures après la fin prévue. */
    public static final Duration OVERRUN = Duration.ofHours(3);
    /** Un lien pour plus tard reste valable 30 jours. */
    public static final Duration LINK_VALIDITY = Duration.ofDays(30);

    private static final String CODE_LETTERS = "abcdefghijkmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** {@code attendedAt} : présence (première entrée dans la salle, ou cochée par l'animateur). */
    @Embeddable
    public record Participant(@Column(name = "member_id", nullable = false) UUID memberId,
                              @Column(name = "organization_id", nullable = false) UUID organizationId,
                              @Column(name = "attended_at") Instant attendedAt) {
    }

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Mode mode;

    @Column(length = 255)
    private String location;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind = Kind.SCHEDULED;

    /** Le lien de la séance : /r/{code}. */
    @Column(name = "join_code", length = 12)
    private String joinCode;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "room_name", length = 100)
    private String roomName;

    @Column(name = "host_member_id", nullable = false)
    private UUID hostMemberId;

    @Column(name = "cohort_id", updatable = false)
    private UUID cohortId;

    @Column(name = "enrollment_id", updatable = false)
    private UUID enrollmentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Audience audience = Audience.INVITED;

    @Column(name = "cohort_activity_id", updatable = false)
    private UUID cohortActivityId;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /** Petite liste, toujours citée avec la séance. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "meeting_participant", joinColumns = @JoinColumn(name = "meeting_id"))
    private Set<Participant> participants = new HashSet<>();

    protected Meeting() {
    }

    public Meeting(UUID hostMemberId, UUID cohortId, UUID enrollmentId, UUID cohortActivityId) {
        this.hostMemberId = hostMemberId;
        this.cohortId = cohortId;
        this.enrollmentId = enrollmentId;
        this.cohortActivityId = cohortActivityId;
    }

    /** Titre, horaires, lieu. Une séance en ligne a toujours une salle (créée à la demande, jamais réutilisée). */
    public void plan(String title, String description, Instant startsAt, int durationMinutes, Mode mode, String location) {
        this.title = title;
        this.description = description;
        this.startsAt = startsAt;
        this.durationMinutes = durationMinutes;
        this.mode = mode;
        this.location = mode == Mode.IN_PERSON ? location : null;
        if (mode == Mode.ONLINE && roomName == null) roomName = "jappo-" + UUID.randomUUID();
        if (mode == Mode.ONLINE && joinCode == null) joinCode = newCode();
        if (mode == Mode.IN_PERSON) {
            roomName = null;
            joinCode = null;
        }
    }

    public Status status(Instant now) {
        if (cancelledAt != null) return Status.CANCELLED;
        if (endedAt != null) return Status.ENDED;
        if (now.isBefore(startsAt)) return Status.UPCOMING;
        if (kind == Kind.LINK) return now.isBefore(closesAt()) ? Status.LIVE : Status.ENDED;
        return now.isBefore(endsAt()) ? Status.LIVE : Status.ENDED;
    }

    /**
     * La salle ouvre 15 minutes avant le début et reste ouverte jusqu'à 3 heures après la fin
     * prévue (un lien pour plus tard : 30 jours), sauf si l'animateur a terminé la séance.
     */
    public boolean isJoinable(Instant now) {
        return mode == Mode.ONLINE && cancelledAt == null && endedAt == null
                && !now.isBefore(startsAt.minus(JOIN_MARGIN)) && now.isBefore(closesAt());
    }

    /** Fermeture de la salle au plus tard. */
    public Instant closesAt() {
        return kind == Kind.LINK ? startsAt.plus(LINK_VALIDITY) : endsAt().plus(OVERRUN);
    }

    /** « Démarrer maintenant » ou lien pour plus tard. */
    public void kind(Kind kind) {
        this.kind = kind == null ? Kind.SCHEDULED : kind;
    }

    /** L'animateur termine la séance pour tout le monde. */
    public void end(Instant at) {
        if (endedAt == null) endedAt = at;
    }

    /** Code de lien façon Meet : « abc-defg-hij ». */
    private static String newCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i == 3 || i == 7) code.append('-');
            code.append(CODE_LETTERS.charAt(RANDOM.nextInt(CODE_LETTERS.length())));
        }
        return code.toString();
    }

    public Instant endsAt() {
        return startsAt.plus(Duration.ofMinutes(durationMinutes));
    }

    /** Remplace les participants en gardant la présence de ceux qui restent. L'animateur n'en fait pas partie. */
    public void replaceParticipants(Set<UUID> memberIds, UUID organizationId) {
        Map<UUID, Participant> kept = participants.stream().collect(Collectors.toMap(Participant::memberId, Function.identity()));
        participants.clear();
        for (UUID id : memberIds) {
            if (id.equals(hostMemberId)) continue;
            participants.add(Optional.ofNullable(kept.get(id)).orElse(new Participant(id, organizationId, null)));
        }
    }

    /** Présence d'un participant ; sans effet pour l'animateur. {@code at} nul : absent. */
    public void markAttendance(UUID memberId, Instant at) {
        participants.stream().filter(p -> p.memberId().equals(memberId)).findFirst().ifPresent(p -> {
            participants.remove(p);
            participants.add(new Participant(p.memberId(), p.organizationId(), at));
        });
    }

    /** Présence de quelqu'un de l'audience, invité nommément ou non (on garde une trace par personne). */
    public void recordAttendance(UUID memberId, UUID organizationId, Instant at) {
        if (memberId.equals(hostMemberId)) return;
        participants.removeIf(p -> p.memberId().equals(memberId));
        participants.add(new Participant(memberId, organizationId, at));
    }

    /** Première entrée dans la salle : vaut présence (les entrées suivantes ne la changent pas). */
    public void recordArrival(UUID memberId, UUID organizationId, Instant at) {
        boolean already = participants.stream().anyMatch(p -> p.memberId().equals(memberId) && p.attendedAt() != null);
        if (!already) recordAttendance(memberId, organizationId, at);
    }

    /** Toute la cohorte, ou l'équipe du projet : il faut le rattachement correspondant. */
    public void openTo(Audience audience) {
        this.audience = audience == null ? Audience.INVITED : audience;
    }

    public Audience getAudience() { return audience; }

    public void cancel(Instant at) {
        this.cancelledAt = at;
    }

    public void writeSummary(String summary) {
        this.summary = summary;
    }

    public boolean involves(UUID memberId) {
        return hostMemberId.equals(memberId) || participants.stream().anyMatch(p -> p.memberId().equals(memberId));
    }

    public Set<UUID> participantIds() {
        return participants.stream().map(Participant::memberId).collect(Collectors.toUnmodifiableSet());
    }

    public Set<Participant> getParticipants() { return Set.copyOf(participants); }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public Instant getStartsAt() { return startsAt; }
    public int getDurationMinutes() { return durationMinutes; }
    public Mode getMode() { return mode; }
    public String getLocation() { return location; }
    public String getRoomName() { return roomName; }
    public UUID getHostMemberId() { return hostMemberId; }
    public UUID getCohortId() { return cohortId; }
    public UUID getEnrollmentId() { return enrollmentId; }
    public UUID getCohortActivityId() { return cohortActivityId; }
    public String getSummary() { return summary; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getEndedAt() { return endedAt; }
    public Kind getKind() { return kind; }
    public String getJoinCode() { return joinCode; }
}
