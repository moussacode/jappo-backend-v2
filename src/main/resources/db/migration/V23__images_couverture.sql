-- Étape 48 : image de couverture d'une offre et de la page d'un coach, montrée en haut des cartes de
-- l'annuaire (comme Fiverr). Sans image, l'écran montre une illustration selon le type ou la spécialité.
ALTER TABLE coach_offer
    ADD COLUMN cover_file_id BINARY(16) NULL AFTER capacity,
    ADD CONSTRAINT fk_coach_offer_cover FOREIGN KEY (cover_file_id, organization_id) REFERENCES stored_file (id, organization_id);

ALTER TABLE coach_profile
    ADD COLUMN cover_file_id BINARY(16) NULL AFTER linkedin_url,
    ADD CONSTRAINT fk_coach_profile_cover FOREIGN KEY (cover_file_id, organization_id) REFERENCES stored_file (id, organization_id);
