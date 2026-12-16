-- Étape 51 : « Coach à la une » de l'annuaire, choisi par l'équipe de la plateforme dans la console,
-- pour une durée limitée (featured_until). Plusieurs à la fois : le plus récent d'abord.
ALTER TABLE coach_profile
    ADD COLUMN featured_from  DATETIME(6) NULL AFTER hidden_at,
    ADD COLUMN featured_until DATETIME(6) NULL AFTER featured_from,
    ADD INDEX ix_coach_profile_featured (featured_until);
