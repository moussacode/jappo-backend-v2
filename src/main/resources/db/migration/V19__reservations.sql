-- Étape 44 : réservations des créneaux d'une offre de coach, sans compte.
-- La place est prise de façon atomique (offer_slot.seats_taken) ; la personne annule avec le lien
-- reçu par email (secret haché), jusqu'à 24 h avant le début.
CREATE TABLE offer_booking (
    id                 BINARY(16)   NOT NULL,
    organization_id    BINARY(16)   NOT NULL,
    offer_id           BINARY(16)   NOT NULL,
    slot_id            BINARY(16)   NOT NULL,
    name               VARCHAR(120) NOT NULL,
    email              VARCHAR(254) NOT NULL,
    phone              VARCHAR(20)  NULL,
    note               VARCHAR(500) NULL,
    -- Langue des emails envoyés à la personne (fr, en).
    locale             VARCHAR(10)  NOT NULL DEFAULT 'fr',
    status             VARCHAR(20)  NOT NULL,
    -- Clé envoyée par le navigateur : un double envoi du formulaire ne réserve qu'une fois.
    idempotency_key    VARCHAR(64)  NOT NULL,
    cancel_token_hash  CHAR(64)     NOT NULL,
    cancelled_at       DATETIME(6)  NULL,
    -- BOOKER (la personne) ou COACH (créneau annulé ou réservation retirée par le coach).
    cancelled_by       VARCHAR(10)  NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by         BINARY(16)   NULL,
    CONSTRAINT pk_offer_booking PRIMARY KEY (id),
    CONSTRAINT uq_offer_booking_idempotency UNIQUE (idempotency_key),
    CONSTRAINT uq_offer_booking_token UNIQUE (cancel_token_hash),
    CONSTRAINT fk_offer_booking_offer FOREIGN KEY (offer_id, organization_id) REFERENCES coach_offer (id, organization_id),
    CONSTRAINT fk_offer_booking_slot FOREIGN KEY (slot_id) REFERENCES offer_slot (id),
    CONSTRAINT ck_offer_booking_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    CONSTRAINT ck_offer_booking_cancelled_by CHECK (cancelled_by IS NULL OR cancelled_by IN ('BOOKER', 'COACH')),
    CONSTRAINT ck_offer_booking_email_lowercase CHECK (CAST(email AS BINARY) = CAST(LOWER(email) AS BINARY)),
    INDEX ix_offer_booking_offer (offer_id, created_at),
    INDEX ix_offer_booking_slot (slot_id, email)
) ENGINE = InnoDB;
