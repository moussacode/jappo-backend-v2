package sn.jappo.chat.domain;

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
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Canal de messagerie : celui d'une cohorte, d'un projet, un canal thématique, ou une
 * conversation privée entre deux membres (docs/produit.md ; docs/api.md, § 8.13).
 */
@Entity
@Table(name = "channel")
public class Channel extends TenantEntity {

    public enum Kind { COHORT, PROJECT, TOPIC, DIRECT }

    /** Membre explicite (conversation privée). */
    @Embeddable
    public record Participant(@Column(name = "member_id", nullable = false) UUID memberId,
                              @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    /** Lu jusqu'à `lastReadAt`, pour un membre. */
    @Embeddable
    public record Read(@Column(name = "member_id", nullable = false) UUID memberId,
                       @Column(name = "organization_id", nullable = false) UUID organizationId,
                       @Column(name = "last_read_at", nullable = false) Instant lastReadAt) {
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Kind kind;

    @Column(length = 80)
    private String name;

    @Column(length = 500)
    private String description;

    @Column(name = "cohort_id", updatable = false)
    private UUID cohortId;

    @Column(name = "project_id", updatable = false)
    private UUID projectId;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "last_message_at")
    private Instant lastMessageAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "channel_member", joinColumns = @JoinColumn(name = "channel_id"))
    private Set<Participant> participants = new HashSet<>();

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "channel_read", joinColumns = @JoinColumn(name = "channel_id"))
    private Set<Read> reads = new HashSet<>();

    protected Channel() {
    }

    public static Channel ofCohort(UUID cohortId) {
        Channel c = new Channel();
        c.kind = Kind.COHORT;
        c.cohortId = cohortId;
        return c;
    }

    public static Channel ofProject(UUID projectId) {
        Channel c = new Channel();
        c.kind = Kind.PROJECT;
        c.projectId = projectId;
        return c;
    }

    /** Canal thématique : pour une cohorte, ou pour toute la structure (`cohortId` nul). */
    public static Channel topic(String name, String description, UUID cohortId) {
        Channel c = new Channel();
        c.kind = Kind.TOPIC;
        c.name = name;
        c.description = description;
        c.cohortId = cohortId;
        return c;
    }

    public static Channel direct(UUID a, UUID b, UUID organizationId) {
        Channel c = new Channel();
        c.kind = Kind.DIRECT;
        c.participants.add(new Participant(a, organizationId));
        c.participants.add(new Participant(b, organizationId));
        return c;
    }

    public Set<UUID> participantIds() {
        return participants.stream().map(Participant::memberId).collect(Collectors.toUnmodifiableSet());
    }

    public Optional<Instant> readBy(UUID memberId) {
        return reads.stream().filter(r -> r.memberId().equals(memberId)).map(Read::lastReadAt).findFirst();
    }

    public void markRead(UUID memberId, UUID organizationId, Instant at) {
        reads.removeIf(r -> r.memberId().equals(memberId));
        reads.add(new Read(memberId, organizationId, at));
    }

    public void touched(Instant at) {
        this.lastMessageAt = at;
    }

    public void describe(String name, String description) {
        this.name = name;
        this.description = description;
    }

    public void archive(Instant at) {
        this.archivedAt = at;
    }

    public Kind getKind() { return kind; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public UUID getCohortId() { return cohortId; }
    public UUID getProjectId() { return projectId; }
    public Instant getArchivedAt() { return archivedAt; }
    public Instant getLastMessageAt() { return lastMessageAt; }
}
