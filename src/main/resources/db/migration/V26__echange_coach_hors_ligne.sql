-- Étape 50b : une réponse écrite hors ligne à un coach (ou par lui) n'est enregistrée qu'une fois,
-- même renvoyée plusieurs fois au retour du réseau (en-tête Idempotency-Key).
ALTER TABLE coach_message
    ADD COLUMN client_key VARCHAR(64) NULL AFTER body,
    ADD CONSTRAINT uk_coach_message_client_key UNIQUE (author_user_id, client_key);
