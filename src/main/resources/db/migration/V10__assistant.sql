-- Assistant IA (étape 27). Les tables ai_conversation et ai_message existent depuis V1 : on y ajoute
-- ce sur quoi porte une conversation (le projet suivi, l'activité ouverte) et la date du dernier
-- message, pour lister les conversations de chacun de la plus récente à la plus ancienne.
ALTER TABLE ai_conversation
    ADD COLUMN enrollment_id BINARY(16) NULL AFTER project_id,
    ADD COLUMN cohort_activity_id BINARY(16) NULL AFTER enrollment_id,
    ADD COLUMN last_message_at DATETIME(6) NULL AFTER archived_at;

UPDATE ai_conversation SET last_message_at = updated_at;

ALTER TABLE ai_conversation
    MODIFY COLUMN last_message_at DATETIME(6) NOT NULL,
    ADD CONSTRAINT fk_ai_conversation_enrollment FOREIGN KEY (enrollment_id, organization_id) REFERENCES enrollment (id, organization_id),
    ADD CONSTRAINT fk_ai_conversation_cohort_activity FOREIGN KEY (cohort_activity_id, organization_id)
        REFERENCES cohort_activity (id, organization_id),
    ADD INDEX ix_ai_conversation_member (member_id, last_message_at);
