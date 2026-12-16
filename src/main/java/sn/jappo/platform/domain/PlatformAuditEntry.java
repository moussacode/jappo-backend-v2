package sn.jappo.platform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.util.UUID;

/** Une action faite depuis la console de la plateforme : qui, quoi, sur quoi, pourquoi. */
@Entity
@Table(name = "platform_audit")
public class PlatformAuditEntry extends BaseEntity {

    /** Codes stables : l'écran les traduit. */
    public enum Action {
        ORGANIZATION_SUSPENDED, ORGANIZATION_REACTIVATED,
        ACCOUNT_BLOCKED, ACCOUNT_UNBLOCKED, PASSWORD_RESET_SENT, VERIFICATION_SENT, ROLE_CHANGED,
        COACH_PROFILE_HIDDEN, COACH_PROFILE_SHOWN, OFFER_HIDDEN, OFFER_SHOWN, REVIEW_HIDDEN, REVIEW_SHOWN,
        COACH_FEATURED, COACH_UNFEATURED
    }

    public enum TargetType { ORGANIZATION, ACCOUNT, COACH_PROFILE, OFFER, REVIEW }

    @Column(name = "actor_id", nullable = false)
    private UUID actorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private Action action;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 20)
    private TargetType targetType;

    @Column(name = "target_id", nullable = false)
    private UUID targetId;

    @Column(name = "target_label", nullable = false, length = 254)
    private String targetLabel;

    @Column(length = 500)
    private String detail;

    protected PlatformAuditEntry() {
    }

    public PlatformAuditEntry(UUID actorId, Action action, TargetType targetType, UUID targetId, String targetLabel, String detail) {
        this.actorId = actorId;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.targetLabel = targetLabel;
        this.detail = detail;
    }
}
