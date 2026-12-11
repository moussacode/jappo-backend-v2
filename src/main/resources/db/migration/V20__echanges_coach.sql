-- Étape 45b : échanges entre une personne inscrite et un coach indépendant, dans JAPPO.
-- Une conversation par personne et par espace de coach ; elle appartient à l'espace du coach.
-- La personne n'est pas membre de l'espace : elle n'y voit que sa conversation.
CREATE TABLE coach_conversation (
    id                BINARY(16)   NOT NULL,
    organization_id   BINARY(16)   NOT NULL,
    user_id           BINARY(16)   NOT NULL,
    last_message_at   DATETIME(6)  NOT NULL,
    -- CLIENT ou COACH : qui a écrit en dernier (pour les non-lus).
    last_author       VARCHAR(10)  NOT NULL,
    last_preview      VARCHAR(200) NOT NULL,
    client_read_at    DATETIME(6)  NULL,
    coach_read_at     DATETIME(6)  NULL,
    -- Le coach peut bloquer : la personne ne peut plus écrire.
    blocked_at        DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)   NULL,
    CONSTRAINT pk_coach_conversation PRIMARY KEY (id),
    CONSTRAINT uq_coach_conversation_user UNIQUE (organization_id, user_id),
    CONSTRAINT uk_coach_conversation_id_org UNIQUE (id, organization_id),
    CONSTRAINT fk_coach_conversation_org FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_coach_conversation_user FOREIGN KEY (user_id) REFERENCES user_account (id),
    CONSTRAINT ck_coach_conversation_author CHECK (last_author IN ('CLIENT', 'COACH')),
    INDEX ix_coach_conversation_user (user_id, last_message_at),
    INDEX ix_coach_conversation_org (organization_id, last_message_at)
) ENGINE = InnoDB;

CREATE TABLE coach_message (
    id                BINARY(16)   NOT NULL,
    organization_id   BINARY(16)   NOT NULL,
    conversation_id   BINARY(16)   NOT NULL,
    author            VARCHAR(10)  NOT NULL,
    author_user_id    BINARY(16)   NOT NULL,
    body              TEXT         NOT NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)   NULL,
    CONSTRAINT pk_coach_message PRIMARY KEY (id),
    CONSTRAINT fk_coach_message_conversation FOREIGN KEY (conversation_id, organization_id) REFERENCES coach_conversation (id, organization_id),
    CONSTRAINT fk_coach_message_author FOREIGN KEY (author_user_id) REFERENCES user_account (id),
    CONSTRAINT ck_coach_message_author CHECK (author IN ('CLIENT', 'COACH')),
    INDEX ix_coach_message_conversation (conversation_id, created_at)
) ENGINE = InnoDB;
