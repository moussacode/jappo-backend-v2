-- Étape 42 : profil public d'un coach indépendant, une page à partager (/c/{slug}).
-- Un profil par espace de coach (structure de type COACH) ; la photo est le logo de l'espace.
CREATE TABLE coach_profile (
    id               BINARY(16)   NOT NULL,
    organization_id  BINARY(16)   NOT NULL,
    -- Adresse de la page publique, unique sur toute la plateforme.
    slug             VARCHAR(60)  NOT NULL,
    headline         VARCHAR(160) NULL,
    bio              TEXT         NULL,
    city             VARCHAR(100) NULL,
    country_code     CHAR(2)      NULL,
    -- Codes séparés par des virgules (CoachProfile.Speciality, codes de langue).
    specialities     VARCHAR(400) NOT NULL DEFAULT '',
    languages        VARCHAR(100) NOT NULL DEFAULT '',
    online           BOOLEAN      NOT NULL DEFAULT TRUE,
    onsite           BOOLEAN      NOT NULL DEFAULT FALSE,
    whatsapp         VARCHAR(30)  NULL,
    linkedin_url     VARCHAR(255) NULL,
    published_at     DATETIME(6)  NULL,
    -- Masqué par l'équipe de la plateforme (modération, étape 45).
    hidden_at        DATETIME(6)  NULL,
    created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by       BINARY(16)   NULL,
    CONSTRAINT pk_coach_profile PRIMARY KEY (id),
    CONSTRAINT uq_coach_profile_org UNIQUE (organization_id),
    CONSTRAINT uq_coach_profile_slug UNIQUE (slug),
    CONSTRAINT fk_coach_profile_org FOREIGN KEY (organization_id) REFERENCES organization (id)
) ENGINE = InnoDB;
