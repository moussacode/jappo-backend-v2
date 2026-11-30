-- Séances comme Google Meet (étape 20b).
-- kind : planifiée, instantanée (« Démarrer maintenant »), ou lien pour plus tard (sans horaire).
-- ended_at : l'animateur a terminé la séance pour tout le monde.
-- join_code : le lien de la séance (/r/{code}), unique sur toute la plateforme.
ALTER TABLE meeting
    ADD COLUMN kind ENUM('SCHEDULED','INSTANT','LINK') NOT NULL DEFAULT 'SCHEDULED' AFTER mode,
    ADD COLUMN join_code VARCHAR(12) NULL AFTER room_name,
    ADD COLUMN ended_at DATETIME(6) NULL AFTER cancelled_at;

UPDATE meeting
SET join_code = LOWER(CONCAT(SUBSTR(MD5(HEX(id)), 1, 3), '-', SUBSTR(MD5(HEX(id)), 4, 4), '-', SUBSTR(MD5(HEX(id)), 8, 3)))
WHERE mode = 'ONLINE';

ALTER TABLE meeting
    ADD CONSTRAINT uk_meeting_join_code UNIQUE (join_code),
    ADD CONSTRAINT ck_meeting_online_code CHECK ((mode = 'ONLINE') = (join_code IS NOT NULL));

-- Personnes extérieures à la structure : invitées par email (lien personnel, entrée directe) ou
-- venues par le lien de la séance (elles demandent à entrer ; quelqu'un de l'équipe les admet).
CREATE TABLE meeting_guest (
    id              BINARY(16)   NOT NULL,
    organization_id BINARY(16)   NOT NULL,
    meeting_id      BINARY(16)   NOT NULL,
    name            VARCHAR(120) NULL,
    email           VARCHAR(254) NULL,
    -- Lien personnel envoyé par email (empreinte seulement)
    invite_hash     CHAR(64)     NULL,
    -- Secret de la personne qui attend, pour suivre sa demande (empreinte seulement)
    secret_hash     CHAR(64)     NULL,
    status          ENUM('INVITED','WAITING','ADMITTED','REFUSED') NOT NULL,
    requested_at    DATETIME(6)  NULL,
    decided_at      DATETIME(6)  NULL,
    decided_by      BINARY(16)   NULL,
    attended_at     DATETIME(6)  NULL,
    created_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by      BINARY(16)   NULL,
    CONSTRAINT pk_meeting_guest PRIMARY KEY (id),
    CONSTRAINT fk_meeting_guest_organization FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_meeting_guest_meeting FOREIGN KEY (meeting_id, organization_id) REFERENCES meeting (id, organization_id) ON DELETE CASCADE,
    CONSTRAINT uk_meeting_guest_invite UNIQUE (invite_hash),
    CONSTRAINT uk_meeting_guest_email UNIQUE (meeting_id, email),
    INDEX ix_meeting_guest_meeting (meeting_id, status)
);
