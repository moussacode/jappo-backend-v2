package sn.jappo.assistant.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** Une conversation d'une personne avec l'assistant, et ce sur quoi elle porte. Privée. */
@Entity
@Table(name = "ai_conversation")
public class AiConversation extends TenantEntity {

    @Column(name = "member_id", nullable = false, updatable = false)
    private UUID memberId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "enrollment_id")
    private UUID enrollmentId;

    @Column(name = "cohort_activity_id")
    private UUID cohortActivityId;

    @Column(name = "cohort_id")
    private UUID cohortId;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    protected AiConversation() {
    }

    public AiConversation(UUID memberId, String title, UUID enrollmentId, UUID cohortActivityId, UUID cohortId, Instant at) {
        this.memberId = memberId;
        this.title = title;
        this.enrollmentId = enrollmentId;
        this.cohortActivityId = cohortActivityId;
        this.cohortId = cohortId;
        this.lastMessageAt = at;
    }

    /** Le sujet peut changer en cours de route (on ouvre une autre activité) : on garde le dernier. */
    public void about(UUID enrollmentId, UUID cohortActivityId, UUID cohortId, Instant at) {
        this.enrollmentId = enrollmentId;
        this.cohortActivityId = cohortActivityId;
        this.cohortId = cohortId;
        this.lastMessageAt = at;
    }

    public void touch(Instant at) {
        this.lastMessageAt = at;
    }

    public UUID getMemberId() { return memberId; }
    public String getTitle() { return title; }
    public UUID getEnrollmentId() { return enrollmentId; }
    public UUID getCohortActivityId() { return cohortActivityId; }
    public UUID getCohortId() { return cohortId; }
    public Instant getLastMessageAt() { return lastMessageAt; }
}
