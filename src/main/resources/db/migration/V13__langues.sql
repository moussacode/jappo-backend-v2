-- Langues (étape 37) : JAPPO existe en français et en anglais. Chaque compte a déjà sa langue
-- (user_account.locale) ; la structure reçoit une langue par défaut, pour ses invitations et
-- les comptes qu'elles créent.
ALTER TABLE organization
    ADD COLUMN default_locale VARCHAR(10) NOT NULL DEFAULT 'fr' AFTER timezone,
    ADD CONSTRAINT ck_organization_default_locale CHECK (default_locale IN ('fr', 'en'));

ALTER TABLE user_account
    ADD CONSTRAINT ck_user_account_locale CHECK (locale IN ('fr', 'en'));
