-- Profil de la structure (étape 25) : type, année de création, adresse et page LinkedIn.
-- Le logo existait déjà (logo_file_id) ; on le relie au fichier téléversé.
ALTER TABLE organization
    ADD COLUMN org_type      VARCHAR(30)  NULL AFTER description,
    ADD COLUMN founded_year  SMALLINT     NULL AFTER org_type,
    ADD COLUMN address       VARCHAR(255) NULL AFTER city,
    ADD COLUMN linkedin_url  VARCHAR(255) NULL AFTER website,
    ADD CONSTRAINT ck_organization_org_type CHECK (org_type IS NULL OR org_type IN
        ('INCUBATOR', 'ACCELERATOR', 'TIERS_LIEU', 'NGO', 'UNIVERSITY', 'PUBLIC', 'OTHER')),
    ADD CONSTRAINT ck_organization_founded_year CHECK (founded_year IS NULL OR founded_year BETWEEN 1900 AND 2100);
