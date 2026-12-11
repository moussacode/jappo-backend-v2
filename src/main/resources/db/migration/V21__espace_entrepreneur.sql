-- Étape 46 : l'espace d'un entrepreneur inscrit sans structure (comme l'acheteur sur une place de marché).
-- Sa fiche projet (secteur, stade, besoins : des codes) que voient les coachs à qui il écrit,
-- et ses coachs favoris. Rien ici n'appartient à une structure : c'est à la personne.
CREATE TABLE client_profile (
    id                BINARY(16)   NOT NULL,
    user_id           BINARY(16)   NOT NULL,
    project_name      VARCHAR(120) NULL,
    summary           VARCHAR(500) NULL,
    -- Codes : AGRICULTURE, FOOD, TECH… (ClientProfile.Sector).
    sector            VARCHAR(30)  NULL,
    -- IDEA, LAUNCH ou GROWTH.
    stage             VARCHAR(20)  NULL,
    -- Besoins : codes de spécialité de coach, séparés par des virgules (3 au plus).
    needs             VARCHAR(200) NOT NULL DEFAULT '',
    city              VARCHAR(100) NULL,
    country_code      CHAR(2)      NULL,
    -- Questions d'accueil répondues ou remises à plus tard : on ne les repose pas.
    onboarded_at      DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)   NULL,
    CONSTRAINT pk_client_profile PRIMARY KEY (id),
    CONSTRAINT uq_client_profile_user UNIQUE (user_id),
    CONSTRAINT fk_client_profile_user FOREIGN KEY (user_id) REFERENCES user_account (id),
    CONSTRAINT ck_client_profile_stage CHECK (stage IS NULL OR stage IN ('IDEA', 'LAUNCH', 'GROWTH'))
) ENGINE = InnoDB;

CREATE TABLE client_favorite (
    id                BINARY(16)   NOT NULL,
    user_id           BINARY(16)   NOT NULL,
    coach_profile_id  BINARY(16)   NOT NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by        BINARY(16)   NULL,
    CONSTRAINT pk_client_favorite PRIMARY KEY (id),
    CONSTRAINT uq_client_favorite UNIQUE (user_id, coach_profile_id),
    CONSTRAINT fk_client_favorite_user FOREIGN KEY (user_id) REFERENCES user_account (id),
    CONSTRAINT fk_client_favorite_coach FOREIGN KEY (coach_profile_id) REFERENCES coach_profile (id) ON DELETE CASCADE,
    INDEX ix_client_favorite_user (user_id, created_at)
) ENGINE = InnoDB;

-- Les réservations d'une personne inscrite se retrouvent par son adresse email.
CREATE INDEX ix_offer_booking_email ON offer_booking (email, created_at);
