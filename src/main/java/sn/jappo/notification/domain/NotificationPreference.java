package sn.jappo.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.util.UUID;

/**
 * Choix d'une personne pour un type de notification : dans JAPPO, par email. Propre au compte
 * (valable dans toutes ses structures). Sans ligne, ce sont les réglages par défaut du type.
 */
@Entity
@Table(name = "notification_preference")
public class NotificationPreference extends BaseEntity {

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "notification_type", nullable = false, updatable = false, length = 60)
    private String type;

    @Column(name = "in_app_enabled", nullable = false)
    private boolean inApp;

    @Column(name = "email_enabled", nullable = false)
    private boolean email;

    protected NotificationPreference() {
    }

    public NotificationPreference(UUID userId, NotificationType type, boolean inApp, boolean email) {
        this.userId = userId;
        this.type = type.code();
        this.inApp = inApp;
        this.email = email;
    }

    public void update(boolean inApp, boolean email) {
        this.inApp = inApp;
        this.email = email;
    }

    public UUID getUserId() { return userId; }
    public String getType() { return type; }
    public boolean isInApp() { return inApp; }
    public boolean isEmail() { return email; }
}
