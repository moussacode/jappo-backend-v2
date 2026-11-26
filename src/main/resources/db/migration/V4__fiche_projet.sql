-- Fiche du projet (étape 11) : accroche, ville, site web, logo, et verrou optimiste
-- (plusieurs porteurs peuvent modifier la fiche).
ALTER TABLE project
    ADD COLUMN tagline      VARCHAR(200)  NULL AFTER name,
    ADD COLUMN city         VARCHAR(100)  NULL AFTER sector,
    ADD COLUMN website      VARCHAR(2048) NULL AFTER city,
    ADD COLUMN logo_file_id BINARY(16)    NULL AFTER website,
    ADD COLUMN version      INT           NOT NULL DEFAULT 0 AFTER logo_file_id,
    ADD CONSTRAINT fk_project_logo FOREIGN KEY (logo_file_id, organization_id) REFERENCES stored_file (id, organization_id);
