-- Ressources personnelles (étape 18) : un entrepreneur garde ses propres liens et fichiers.
-- owner_member_id nul : ressource de la bibliothèque de la structure (gérée par l'équipe).
-- project_id : ressource personnelle partagée avec les porteurs de ce projet (nul : privée).
ALTER TABLE resource
    ADD COLUMN owner_member_id BINARY(16) NULL AFTER archived_at,
    ADD COLUMN project_id      BINARY(16) NULL AFTER owner_member_id,
    ADD CONSTRAINT fk_resource_owner FOREIGN KEY (owner_member_id, organization_id) REFERENCES member (id, organization_id),
    ADD CONSTRAINT fk_resource_project FOREIGN KEY (project_id, organization_id) REFERENCES project (id, organization_id),
    ADD CONSTRAINT ck_resource_shared_needs_owner CHECK (project_id IS NULL OR owner_member_id IS NOT NULL),
    ADD INDEX ix_resource_owner (owner_member_id),
    ADD INDEX ix_resource_project (project_id);
