package sn.jappo.shared.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import sn.jappo.shared.security.CurrentUser;

import java.time.Clock;
import java.util.UUID;

@Configuration
public class CoreConfig {

    /** Horloge unique de l'application (remplaçable dans les tests). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Auteur des créations (created_by) : le compte connecté, s'il y en a un. */
    @Bean
    AuditorAware<UUID> currentAuditor() {
        return CurrentUser::optionalId;
    }
}
