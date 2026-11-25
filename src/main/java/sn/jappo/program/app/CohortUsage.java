package sn.jappo.program.app;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

/**
 * Nombre de cohortes lancées sur un programme : un programme qui en a ne se supprime pas, il
 * s'archive (docs/produit.md, § 6.1). Le module des cohortes fournira l'implémentation ; tant
 * qu'il n'existe pas, aucun programme n'a de cohorte.
 */
public interface CohortUsage {

    long countCohorts(UUID programId);

    @Configuration
    class Default {
        @Bean
        @ConditionalOnMissingBean(CohortUsage.class)
        CohortUsage noCohortsYet() {
            return programId -> 0;
        }
    }
}
