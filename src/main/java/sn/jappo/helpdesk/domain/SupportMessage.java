package sn.jappo.helpdesk.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.util.UUID;

/** Un message du fil d'une demande. Une note interne n'est lue que par l'équipe. */
@Entity
@Table(name = "support_message")
public class SupportMessage extends BaseEntity {

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "author_id")
    private UUID authorId;

    @Column(name = "from_staff", nullable = false)
    private boolean fromStaff;

    @Column(nullable = false)
    private boolean internal;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String body;

    protected SupportMessage() {
    }

    public SupportMessage(UUID requestId, UUID authorId, boolean fromStaff, boolean internal, String body) {
        this.requestId = requestId;
        this.authorId = authorId;
        this.fromStaff = fromStaff;
        this.internal = internal;
        this.body = body;
    }

    public UUID getRequestId() { return requestId; }
    public boolean isInternal() { return internal; }
}
