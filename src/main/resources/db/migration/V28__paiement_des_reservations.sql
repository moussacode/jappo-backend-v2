-- Étape 52 : les réservations payantes se paient dans JAPPO, avec un compte.
-- Une réservation payante attend son paiement (PENDING_PAYMENT) : la place est gardée jusqu'à
-- hold_until, puis rendue (EXPIRED) si rien n'est payé. Le prix est recopié au moment de réserver.
ALTER TABLE offer_booking
    DROP CHECK ck_offer_booking_status,
    ADD CONSTRAINT ck_offer_booking_status CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CANCELLED', 'EXPIRED')),
    ADD COLUMN user_id    BINARY(16)  NULL AFTER slot_id,
    ADD COLUMN hold_until DATETIME(6) NULL AFTER status,
    ADD COLUMN amount     INT         NULL AFTER hold_until,
    ADD COLUMN currency   CHAR(3)     NULL AFTER amount,
    ADD COLUMN paid_at    DATETIME(6) NULL AFTER currency,
    ADD CONSTRAINT ck_offer_booking_amount CHECK (amount IS NULL OR amount > 0),
    ADD INDEX ix_offer_booking_hold (status, hold_until),
    ADD INDEX ix_offer_booking_user (user_id);

-- Un essai de paiement d'une réservation. Une ligne par essai, jamais réécrite après son issue
-- (SUCCEEDED ou FAILED) ; la confirmation du prestataire (provider_ref) ne compte qu'une fois.
CREATE TABLE booking_payment (
    id               BINARY(16)   NOT NULL,
    organization_id  BINARY(16)   NOT NULL,
    booking_id       BINARY(16)   NOT NULL,
    provider         VARCHAR(20)  NOT NULL,
    provider_ref     VARCHAR(100) NOT NULL,
    -- MOBILE_MONEY ou CARD
    method           VARCHAR(20)  NOT NULL,
    phone            VARCHAR(20)  NULL,
    amount           INT          NOT NULL,
    currency         CHAR(3)      NOT NULL,
    status           VARCHAR(20)  NOT NULL,
    failure_code     VARCHAR(40)  NULL,
    -- Payé alors que la place n'existait plus (délai dépassé, plus de place) : à rembourser (étape 54).
    refund_due       BOOLEAN      NOT NULL DEFAULT FALSE,
    idempotency_key  VARCHAR(64)  NOT NULL,
    settled_at       DATETIME(6)  NULL,
    created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by       BINARY(16)   NULL,
    CONSTRAINT pk_booking_payment PRIMARY KEY (id),
    CONSTRAINT uq_booking_payment_ref UNIQUE (provider, provider_ref),
    CONSTRAINT uq_booking_payment_idempotency UNIQUE (idempotency_key),
    CONSTRAINT fk_booking_payment_booking FOREIGN KEY (booking_id) REFERENCES offer_booking (id),
    CONSTRAINT ck_booking_payment_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_booking_payment_method CHECK (method IN ('MOBILE_MONEY', 'CARD')),
    CONSTRAINT ck_booking_payment_amount CHECK (amount > 0),
    INDEX ix_booking_payment_booking (booking_id, created_at),
    INDEX ix_booking_payment_pending (status, provider, created_at)
) ENGINE = InnoDB;
