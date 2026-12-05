package sn.jappo.shared.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.domain.AuditorAware;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.security.CurrentUser;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Configuration
public class CoreConfig {

    /** Horloge unique de l'application (remplaçable dans les tests). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Langue de chaque requête : en-tête Accept-Language, limité aux langues prises en charge. */
    @Bean
    LocaleResolver localeResolver() {
        AcceptHeaderLocaleResolver resolver = new AcceptHeaderLocaleResolver();
        resolver.setSupportedLocales(Languages.LOCALES);
        resolver.setDefaultLocale(Locale.of(Languages.DEFAULT));
        return resolver;
    }

    /** Auteur des créations (created_by) : le compte connecté, s'il y en a un. */
    @Bean
    AuditorAware<UUID> currentAuditor() {
        return CurrentUser::optionalId;
    }

    /** Dates d'audit (created_at, updated_at) lues sur la même horloge que les règles métier. */
    @Bean
    DateTimeProvider auditingDateTimeProvider(Clock clock) {
        return () -> Optional.of(clock.instant());
    }
}
