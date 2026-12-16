-- Étape 47 : avis sur les coachs (comme Malt ou Airbnb). Seule une personne qui a réservé une séance
-- passée, non annulée, peut en laisser un, une fois par réservation. L'avis appartient à la personne,
-- pas à une structure ; l'équipe de la plateforme peut le masquer.
CREATE TABLE coach_review (
    id                BINARY(16)    NOT NULL,
    -- L'espace du coach évalué.
    organization_id   BINARY(16)    NOT NULL,
    booking_id        BINARY(16)    NOT NULL,
    author_user_id    BINARY(16)    NOT NULL,
    rating            INT           NOT NULL,
    comment           VARCHAR(1000) NULL,
    hidden_at         DATETIME(6)   NULL,
    created_at        DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)    NULL,
    CONSTRAINT pk_coach_review PRIMARY KEY (id),
    CONSTRAINT uq_coach_review_booking UNIQUE (booking_id),
    CONSTRAINT fk_coach_review_org FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_coach_review_booking FOREIGN KEY (booking_id) REFERENCES offer_booking (id),
    CONSTRAINT fk_coach_review_author FOREIGN KEY (author_user_id) REFERENCES user_account (id),
    CONSTRAINT ck_coach_review_rating CHECK (rating BETWEEN 1 AND 5),
    INDEX ix_coach_review_org (organization_id, created_at)
) ENGINE = InnoDB;
