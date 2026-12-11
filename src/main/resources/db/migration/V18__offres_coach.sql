-- Étape 43 : offres d'un coach indépendant et leurs créneaux.
-- Un atelier (en groupe), une séance individuelle ou un programme ; chaque offre a des créneaux
-- datés (pour un programme : ses dates de démarrage). Les heures sont en UTC.
CREATE TABLE coach_offer (
    id                BINARY(16)   NOT NULL,
    organization_id   BINARY(16)   NOT NULL,
    kind              VARCHAR(20)  NOT NULL,
    -- Adresse de la page publique de l'offre (/o/{slug}), unique sur la plateforme.
    slug              VARCHAR(80)  NOT NULL,
    title             VARCHAR(150) NOT NULL,
    summary           VARCHAR(300) NULL,
    description       TEXT         NULL,
    online            BOOLEAN      NOT NULL DEFAULT TRUE,
    location          VARCHAR(255) NULL,
    duration_minutes  INT          NOT NULL,
    -- Prix affiché, en unités de la devise (pas de paiement pour l'instant) ; NULL : gratuit.
    price_amount      INT          NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'XOF',
    -- Places par créneau (1 pour une séance individuelle).
    capacity          INT          NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    published_at      DATETIME(6)  NULL,
    hidden_at         DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)   NULL,
    CONSTRAINT pk_coach_offer PRIMARY KEY (id),
    CONSTRAINT uq_coach_offer_slug UNIQUE (slug),
    CONSTRAINT uk_coach_offer_id_org UNIQUE (id, organization_id),
    CONSTRAINT fk_coach_offer_org FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT ck_coach_offer_kind CHECK (kind IN ('WORKSHOP', 'ONE_TO_ONE', 'PROGRAM')),
    CONSTRAINT ck_coach_offer_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT ck_coach_offer_capacity CHECK (capacity BETWEEN 1 AND 500),
    INDEX ix_coach_offer_org (organization_id, status)
) ENGINE = InnoDB;

CREATE TABLE offer_slot (
    id                BINARY(16)   NOT NULL,
    organization_id   BINARY(16)   NOT NULL,
    offer_id          BINARY(16)   NOT NULL,
    starts_at         DATETIME(6)  NOT NULL,
    ends_at           DATETIME(6)  NOT NULL,
    capacity          INT          NOT NULL,
    -- Places prises (étape 44 : décrémentées de façon atomique à la réservation).
    seats_taken       INT          NOT NULL DEFAULT 0,
    cancelled_at      DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)   NULL,
    CONSTRAINT pk_offer_slot PRIMARY KEY (id),
    CONSTRAINT fk_offer_slot_offer FOREIGN KEY (offer_id, organization_id) REFERENCES coach_offer (id, organization_id),
    CONSTRAINT ck_offer_slot_seats CHECK (seats_taken >= 0 AND seats_taken <= capacity),
    CONSTRAINT ck_offer_slot_times CHECK (ends_at > starts_at),
    INDEX ix_offer_slot_offer (offer_id, starts_at)
) ENGINE = InnoDB;
