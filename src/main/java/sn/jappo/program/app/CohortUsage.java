package sn.jappo.program.app;

import java.util.UUID;

/**
 * Nombre de cohortes lancées sur un programme : un programme qui en a ne se supprime pas, il
 * s'archive (docs/produit.md, § 6.1). Implémenté par le module Cohortes.
 */
public interface CohortUsage {

    long countCohorts(UUID programId);
}
