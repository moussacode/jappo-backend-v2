-- Messagerie (étape 19), à la manière de Slack : des canaux et leurs messages.
--   COHORT  : un canal par cohorte (coachs et porteurs des projets en cours), créé tout seul.
--   PROJECT : un canal par projet (ses porteurs et les coachs de sa cohorte), créé tout seul.
--   TOPIC   : un canal thématique, créé par l'admin ou un coach : pour une cohorte, ou pour toute la structure.
--   DIRECT  : une conversation privée entre deux membres (channel_member).
-- Les audiences des canaux de cohorte, de projet et thématiques se calculent : rien à tenir à jour
-- quand un projet entre ou sort d'une cohorte.
CREATE TABLE channel (
    id                 BINARY(16)   NOT NULL,
    organization_id    BINARY(16)   NOT NULL,
    kind               ENUM('COHORT','PROJECT','TOPIC','DIRECT') NOT NULL,
    name               VARCHAR(80)  NULL,
    description        VARCHAR(500) NULL,
    cohort_id          BINARY(16)   NULL,
    project_id         BINARY(16)   NULL,
    archived_at        DATETIME(6)  NULL,
    last_message_at    DATETIME(6)  NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_channel PRIMARY KEY (id),
    CONSTRAINT uk_channel_id_org UNIQUE (id, organization_id),
    CONSTRAINT fk_channel_organization FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_channel_cohort FOREIGN KEY (cohort_id, organization_id) REFERENCES cohort (id, organization_id),
    CONSTRAINT fk_channel_project FOREIGN KEY (project_id, organization_id) REFERENCES project (id, organization_id),
    CONSTRAINT fk_channel_created_by FOREIGN KEY (created_by) REFERENCES user_account (id),
    CONSTRAINT ck_channel_scope CHECK (
        (kind = 'COHORT' AND cohort_id IS NOT NULL AND project_id IS NULL)
        OR (kind = 'PROJECT' AND project_id IS NOT NULL AND cohort_id IS NULL)
        OR (kind = 'TOPIC' AND name IS NOT NULL AND project_id IS NULL)
        OR (kind = 'DIRECT' AND cohort_id IS NULL AND project_id IS NULL)),
    -- Un seul canal automatique par cohorte et par projet
    cohort_key         BINARY(16) GENERATED ALWAYS AS (CASE WHEN kind = 'COHORT' THEN cohort_id END) STORED,
    project_key        BINARY(16) GENERATED ALWAYS AS (CASE WHEN kind = 'PROJECT' THEN project_id END) STORED,
    CONSTRAINT uk_channel_cohort UNIQUE (cohort_key),
    CONSTRAINT uk_channel_project UNIQUE (project_key),
    INDEX ix_channel_org_kind (organization_id, kind)
) ENGINE = InnoDB;

-- Membres explicites : les deux personnes d'une conversation privée.
CREATE TABLE channel_member (
    organization_id    BINARY(16)   NOT NULL,
    channel_id         BINARY(16)   NOT NULL,
    member_id          BINARY(16)   NOT NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_channel_member PRIMARY KEY (channel_id, member_id),
    CONSTRAINT fk_channel_member_organization FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_channel_member_channel FOREIGN KEY (channel_id, organization_id) REFERENCES channel (id, organization_id),
    CONSTRAINT fk_channel_member_member FOREIGN KEY (member_id, organization_id) REFERENCES member (id, organization_id),
    CONSTRAINT fk_channel_member_created_by FOREIGN KEY (created_by) REFERENCES user_account (id),
    INDEX ix_channel_member_member (member_id)
) ENGINE = InnoDB;

-- Messages : un texte, et facultativement un fichier joint ou une ressource partagée.
CREATE TABLE message (
    id                 BINARY(16)   NOT NULL,
    organization_id    BINARY(16)   NOT NULL,
    channel_id         BINARY(16)   NOT NULL,
    author_member_id   BINARY(16)   NOT NULL,
    body               TEXT         NULL,
    file_id            BINARY(16)   NULL,
    resource_id        BINARY(16)   NULL,
    edited_at          DATETIME(6)  NULL,
    deleted_at         DATETIME(6)  NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_message PRIMARY KEY (id),
    CONSTRAINT uk_message_id_org UNIQUE (id, organization_id),
    CONSTRAINT fk_message_organization FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_message_channel FOREIGN KEY (channel_id, organization_id) REFERENCES channel (id, organization_id),
    CONSTRAINT fk_message_author FOREIGN KEY (author_member_id, organization_id) REFERENCES member (id, organization_id),
    CONSTRAINT fk_message_file FOREIGN KEY (file_id, organization_id) REFERENCES stored_file (id, organization_id),
    CONSTRAINT fk_message_resource FOREIGN KEY (resource_id, organization_id) REFERENCES resource (id, organization_id),
    CONSTRAINT fk_message_created_by FOREIGN KEY (created_by) REFERENCES user_account (id),
    CONSTRAINT ck_message_content CHECK (body IS NOT NULL OR file_id IS NOT NULL OR resource_id IS NOT NULL OR deleted_at IS NOT NULL),
    INDEX ix_message_channel_created (channel_id, created_at),
    INDEX ix_message_channel_files (channel_id, file_id, resource_id)
) ENGINE = InnoDB;

-- Lu jusqu'où : pour les pastilles « non lus » de chaque canal.
CREATE TABLE channel_read (
    organization_id    BINARY(16)   NOT NULL,
    channel_id         BINARY(16)   NOT NULL,
    member_id          BINARY(16)   NOT NULL,
    last_read_at       DATETIME(6)  NOT NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_channel_read PRIMARY KEY (channel_id, member_id),
    CONSTRAINT fk_channel_read_organization FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_channel_read_channel FOREIGN KEY (channel_id, organization_id) REFERENCES channel (id, organization_id),
    CONSTRAINT fk_channel_read_member FOREIGN KEY (member_id, organization_id) REFERENCES member (id, organization_id),
    CONSTRAINT fk_channel_read_created_by FOREIGN KEY (created_by) REFERENCES user_account (id)
) ENGINE = InnoDB;
