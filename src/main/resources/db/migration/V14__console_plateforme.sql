-- Étape 39 : console de la plateforme.
-- Rôle SUPPORT (l'équipe qui répond aux demandes) et journal des actions faites depuis la console.

ALTER TABLE user_account
    MODIFY platform_role ENUM('USER','SUPPORT','SUPER_ADMIN') NOT NULL DEFAULT 'USER';

-- Qui a fait quoi, sur quelle structure ou quel compte, et pourquoi. Le libellé de la cible est
-- recopié pour que le journal reste lisible même si la cible change de nom.
CREATE TABLE platform_audit (
    id                 BINARY(16)   NOT NULL,
    actor_id           BINARY(16)   NOT NULL,
    action             VARCHAR(40)  NOT NULL,
    target_type        VARCHAR(20)  NOT NULL,
    target_id          BINARY(16)   NOT NULL,
    target_label       VARCHAR(254) NOT NULL,
    detail             VARCHAR(500) NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_platform_audit PRIMARY KEY (id),
    CONSTRAINT fk_platform_audit_actor FOREIGN KEY (actor_id) REFERENCES user_account (id),
    INDEX ix_platform_audit_created (created_at),
    INDEX ix_platform_audit_target (target_id, created_at)
) ENGINE = InnoDB;
