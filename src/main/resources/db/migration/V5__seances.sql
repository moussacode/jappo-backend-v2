-- Séances (étape 15).
-- Présence : posée à la première entrée dans la salle de visio, ou cochée par l'animateur
-- (séance en présentiel). Nulle : absent ou pas encore venu.
ALTER TABLE meeting_participant
    ADD COLUMN attended_at DATETIME(6) NULL AFTER member_id;

-- Lister les séances d'une cohorte ou d'un projet, retrouver celle d'une activité.
ALTER TABLE meeting
    ADD INDEX ix_meeting_cohort (cohort_id, starts_at),
    ADD INDEX ix_meeting_enrollment (enrollment_id, starts_at),
    ADD INDEX ix_meeting_cohort_activity (cohort_activity_id);
