-- Étape 49 : JAPPO existe aussi en wolof (wo) et en shingazidja, le comorien de Grande Comore
-- (zdj, ISO 639-3). Les comptes et les structures peuvent choisir ces langues.
ALTER TABLE organization
    DROP CHECK ck_organization_default_locale,
    ADD CONSTRAINT ck_organization_default_locale CHECK (default_locale IN ('fr', 'en', 'wo', 'zdj'));

ALTER TABLE user_account
    DROP CHECK ck_user_account_locale,
    ADD CONSTRAINT ck_user_account_locale CHECK (locale IN ('fr', 'en', 'wo', 'zdj'));
