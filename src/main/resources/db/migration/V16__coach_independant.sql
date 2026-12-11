-- Étape 41 : coach indépendant. Son espace est une structure de type COACH dont il est l'admin :
-- il retrouve programmes, parcours, séances et messages sans nouveau rôle ni code en double.

ALTER TABLE organization DROP CHECK ck_organization_org_type;
ALTER TABLE organization
    ADD CONSTRAINT ck_organization_org_type CHECK (org_type IS NULL OR org_type IN
        ('INCUBATOR', 'ACCELERATOR', 'TIERS_LIEU', 'NGO', 'UNIVERSITY', 'PUBLIC', 'OTHER', 'COACH'));
