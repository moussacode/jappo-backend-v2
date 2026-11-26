package sn.jappo.cohort.app;

import sn.jappo.cohort.domain.DeliverableStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Port vers le module Livrables : l'état des livrables dont la progression a besoin (activité
 * terminée quand son livrable est validé, échéance de correction, retour en attente). Le module
 * Cohortes ne dépend ainsi pas du module Livrables.
 */
public interface DeliverableStates {

    /**
     * @param approvedAt        date de validation (statut APPROVED)
     * @param correctionDueDate échéance de correction fixée par le coach (statut CHANGES_REQUESTED)
     * @param submittedAt       date du dernier rendu
     * @param versionCount      nombre de versions rendues
     */
    record State(DeliverableStatus status, Instant approvedAt, LocalDate correctionDueDate, Instant submittedAt, int versionCount) {
    }

    /** Par participation, puis par activité de la cohorte. Une activité absente : rien n'a été commencé. */
    Map<UUID, Map<UUID, State>> of(Collection<UUID> enrollmentIds);
}
