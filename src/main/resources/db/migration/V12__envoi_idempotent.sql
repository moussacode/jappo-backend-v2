-- Rendu sans doublon (étape 26) : l'écran envoie une clé par tentative de rendu. Si la même clé
-- revient (réseau coupé, nouvel essai), on renvoie le livrable tel quel au lieu de créer une version.
ALTER TABLE deliverable_version
    ADD COLUMN submission_key VARCHAR(64) NULL AFTER submitted_by_member_id,
    ADD CONSTRAINT uk_deliverable_version_submission_key UNIQUE (deliverable_id, submission_key);
