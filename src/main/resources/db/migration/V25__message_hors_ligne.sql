-- Envoi hors ligne (étape 50) : un message écrit sans réseau part au retour de la connexion, avec une
-- clé choisie par l'écran. Si la même clé revient (réponse perdue, nouvel essai), on renvoie le
-- message déjà créé au lieu d'en créer un second.
ALTER TABLE message
    ADD COLUMN client_key VARCHAR(64) NULL AFTER resource_id,
    ADD CONSTRAINT uk_message_client_key UNIQUE (author_member_id, client_key);
