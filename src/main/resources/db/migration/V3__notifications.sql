-- Notifications (étape 10).
-- 1. Préférences : un identifiant propre (comme toute entité), une ligne par personne et par type.
--    La table n'était pas encore utilisée.
DROP TABLE notification_preference;

CREATE TABLE notification_preference (
    id                 BINARY(16)   NOT NULL,
    user_id            BINARY(16)   NOT NULL,
    notification_type  VARCHAR(60)  NOT NULL,
    email_enabled      BOOLEAN      NOT NULL,
    in_app_enabled     BOOLEAN      NOT NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_notification_preference PRIMARY KEY (id),
    CONSTRAINT uk_notification_preference_user_type UNIQUE (user_id, notification_type),
    CONSTRAINT fk_notification_preference_user FOREIGN KEY (user_id) REFERENCES user_account (id),
    CONSTRAINT fk_notification_preference_created_by FOREIGN KEY (created_by) REFERENCES user_account (id)
) ENGINE = InnoDB;

-- 2. File d'envoi des emails (outbox) : une notification à envoyer par email porte sa date
--    d'envoi prévue ; la tâche d'envoi la marque envoyée. Les messages rapprochés partent ensemble.
ALTER TABLE notification
    ADD COLUMN email_due_at   DATETIME(6) NULL AFTER read_at,
    ADD COLUMN emailed_at     DATETIME(6) NULL AFTER email_due_at,
    ADD COLUMN email_attempts SMALLINT    NOT NULL DEFAULT 0 AFTER emailed_at,
    ADD INDEX ix_notification_email_due (emailed_at, email_due_at);
