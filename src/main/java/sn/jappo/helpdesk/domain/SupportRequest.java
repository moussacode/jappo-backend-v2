package sn.jappo.helpdesk.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Une demande d'aide adressée à l'équipe JAPPO. Hors structure : seule l'équipe de la plateforme
 * la voit, jamais les admins de la structure de la personne.
 */
@Entity
@Table(name = "support_request")
public class SupportRequest extends BaseEntity {

    /** Codes stables : l'écran les traduit. */
    public enum Category { QUESTION, BUG, ACCOUNT, BILLING, SUGGESTION, OTHER }

    /**
     * OPEN : nouvelle ou relancée par la personne ; IN_PROGRESS : l'équipe s'en occupe ;
     * WAITING : l'équipe attend une réponse ; RESOLVED : réglée (une réponse la rouvre).
     */
    public enum Status { OPEN, IN_PROGRESS, WAITING, RESOLVED }

    @Column(name = "requester_id")
    private UUID requesterId;

    @Column(name = "requester_email", nullable = false, length = 254)
    private String requesterEmail;

    @Column(name = "requester_name", nullable = false, length = 160)
    private String requesterName;

    @Column(name = "requester_locale", nullable = false, length = 10)
    private String requesterLocale;

    @Column(name = "organization_id")
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Category category;

    @Column(nullable = false, length = 200)
    private String subject;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.OPEN;

    @Column(name = "assignee_id")
    private UUID assigneeId;

    @Column(name = "page_url", length = 500)
    private String pageUrl;

    @Column(name = "user_agent", length = 300)
    private String userAgent;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    protected SupportRequest() {
    }

    public SupportRequest(UUID requesterId, String requesterEmail, String requesterName, String requesterLocale,
                          UUID organizationId, Category category, String subject, String pageUrl, String userAgent, Instant at) {
        this.requesterId = requesterId;
        this.requesterEmail = requesterEmail;
        this.requesterName = requesterName;
        this.requesterLocale = requesterLocale;
        this.organizationId = organizationId;
        this.category = category;
        this.subject = subject;
        this.pageUrl = truncate(pageUrl, 500);
        this.userAgent = truncate(userAgent, 300);
        this.lastActivityAt = at;
    }

    /** La personne écrit : une demande réglée ou en attente revient à l'équipe. */
    public void requesterReplied(Instant at) {
        if (status == Status.RESOLVED || status == Status.WAITING) status = assigneeId == null ? Status.OPEN : Status.IN_PROGRESS;
        lastActivityAt = at;
    }

    /** L'équipe répond : la balle est dans le camp de la personne. */
    public void staffReplied(UUID staffId, Instant at) {
        if (assigneeId == null) assigneeId = staffId;
        if (status != Status.RESOLVED) status = Status.WAITING;
        lastActivityAt = at;
    }

    public void touch(Instant at) {
        lastActivityAt = at;
    }

    public void assign(UUID staffId) {
        assigneeId = staffId;
        if (staffId != null && status == Status.OPEN) status = Status.IN_PROGRESS;
    }

    public void changeStatus(Status status) {
        this.status = status;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    public UUID getRequesterId() { return requesterId; }
    public String getRequesterEmail() { return requesterEmail; }
    public String getRequesterName() { return requesterName; }
    public String getRequesterLocale() { return requesterLocale; }
    public UUID getOrganizationId() { return organizationId; }
    public Category getCategory() { return category; }
    public String getSubject() { return subject; }
    public Status getStatus() { return status; }
    public UUID getAssigneeId() { return assigneeId; }
    public Instant getLastActivityAt() { return lastActivityAt; }
}
