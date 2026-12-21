-- Photo de profil d'une personne : une par compte, la même dans toutes ses structures. Le
-- navigateur la recadre (carré) et la réduit avant l'envoi ; le contenu est dans le stockage de
-- fichiers (clé photo_key), le type est celui détecté sur le contenu réel.
ALTER TABLE user_account
    ADD COLUMN photo_key        VARCHAR(120) NULL AFTER locale,
    ADD COLUMN photo_type       VARCHAR(30)  NULL AFTER photo_key,
    ADD COLUMN photo_updated_at DATETIME(6)  NULL AFTER photo_type;
