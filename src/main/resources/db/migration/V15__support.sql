-- Étape 40 : support. Une demande d'aide (avec ou sans compte) et son fil de messages.
-- Seule l'équipe de la plateforme (support, super-admin) les traite ; les admins de structure
-- ne voient pas les demandes de leurs membres.

CREATE TABLE support_request (
    id                 BINARY(16)   NOT NULL,
    -- Personne connectée ; NULL pour une demande envoyée sans compte (page de connexion).
    requester_id       BINARY(16)   NULL,
    requester_email    VARCHAR(254) NOT NULL,
    requester_name     VARCHAR(160) NOT NULL,
    requester_locale   VARCHAR(10)  NOT NULL DEFAULT 'fr',
    -- Structure ouverte au moment de la demande (contexte seulement, aucun droit).
    organization_id    BINARY(16)   NULL,
    category           VARCHAR(20)  NOT NULL,
    subject            VARCHAR(200) NOT NULL,
    status             VARCHAR(20)  NOT NULL,
    assignee_id        BINARY(16)   NULL,
    page_url           VARCHAR(500) NULL,
    user_agent         VARCHAR(300) NULL,
    last_activity_at   DATETIME(6)  NOT NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_support_request PRIMARY KEY (id),
    CONSTRAINT fk_support_request_requester FOREIGN KEY (requester_id) REFERENCES user_account (id),
    CONSTRAINT fk_support_request_assignee FOREIGN KEY (assignee_id) REFERENCES user_account (id),
    INDEX ix_support_request_requester (requester_id, last_activity_at),
    INDEX ix_support_request_status (status, last_activity_at)
) ENGINE = InnoDB;

CREATE TABLE support_message (
    id                 BINARY(16)   NOT NULL,
    request_id         BINARY(16)   NOT NULL,
    -- NULL : message de la personne sans compte.
    author_id          BINARY(16)   NULL,
    from_staff         BOOLEAN      NOT NULL DEFAULT FALSE,
    -- Note interne de l'équipe : jamais montrée à la personne.
    internal           BOOLEAN      NOT NULL DEFAULT FALSE,
    body               TEXT         NOT NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_support_message PRIMARY KEY (id),
    CONSTRAINT fk_support_message_request FOREIGN KEY (request_id) REFERENCES support_request (id) ON DELETE CASCADE,
    CONSTRAINT fk_support_message_author FOREIGN KEY (author_id) REFERENCES user_account (id),
    INDEX ix_support_message_request (request_id, created_at)
) ENGINE = InnoDB;
