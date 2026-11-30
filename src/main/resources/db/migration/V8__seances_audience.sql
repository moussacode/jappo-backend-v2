-- Séances v2 (étape 20) : une séance peut être ouverte à toute une cohorte ou à l'équipe d'un projet.
-- Son audience se calcule alors : les entrepreneurs qui rejoignent la cohorte ensuite sont invités aussi.
-- INVITED : seulement les personnes choisies (meeting_participant).
ALTER TABLE meeting
    ADD COLUMN audience ENUM('INVITED','COHORT','PROJECT') NOT NULL DEFAULT 'INVITED' AFTER enrollment_id,
    ADD CONSTRAINT ck_meeting_audience CHECK ((audience <> 'COHORT' OR cohort_id IS NOT NULL) AND (audience <> 'PROJECT' OR enrollment_id IS NOT NULL));
