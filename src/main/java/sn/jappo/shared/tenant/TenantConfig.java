package sn.jappo.shared.tenant;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

/** Branche la structure active (TenantContext) sur le filtre @TenantId d'Hibernate. */
@Configuration
public class TenantConfig {

    @Bean
    CurrentTenantIdentifierResolver<UUID> tenantResolver() {
        return new CurrentTenantIdentifierResolver<>() {
            @Override
            public UUID resolveCurrentTenantIdentifier() {
                return TenantContext.raw();
            }

            @Override
            public boolean validateExistingCurrentSessions() {
                return false;
            }

            @Override
            public boolean isRoot(UUID tenantId) {
                return TenantContext.ROOT.equals(tenantId);
            }
        };
    }

    @Bean
    HibernatePropertiesCustomizer tenantResolverCustomizer(CurrentTenantIdentifierResolver<UUID> resolver) {
        return properties -> properties.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);
    }
}
