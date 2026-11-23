package sn.jappo.shared.tenant;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Structure active pour le fil d'exécution courant. Fixée par OrganizationContextFilter
 * pour les routes /api/v1/orgs/{orgId}/…, et vidée à la fin de la requête.
 *
 * Sans structure active, Hibernate reçoit NONE : les entités de structure ne sont pas
 * visibles (choix sûr par défaut). ROOT désactive le filtre : réservé à SystemScope.
 */
public final class TenantContext {

    /** Aucune structure : toute lecture d'entité de structure renvoie vide. */
    public static final UUID NONE = new UUID(0L, 0L);
    /** Accès système (traitements planifiés d'administration) : filtre désactivé. */
    public static final UUID ROOT = new UUID(0L, 1L);

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static Optional<UUID> current() {
        UUID value = CURRENT.get();
        return value == null || NONE.equals(value) || ROOT.equals(value) ? Optional.empty() : Optional.of(value);
    }

    /** Structure active ; erreur de programmation si aucune n'est fixée. */
    public static UUID require() {
        return current().orElseThrow(() -> new IllegalStateException("Aucune structure active."));
    }

    static UUID raw() {
        UUID value = CURRENT.get();
        return value == null ? NONE : value;
    }

    public static void set(UUID organizationId) {
        CURRENT.set(organizationId);
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** Exécute avec une structure donnée, puis rétablit la précédente. */
    public static <T> T callAs(UUID organizationId, Supplier<T> action) {
        UUID previous = CURRENT.get();
        CURRENT.set(organizationId);
        try {
            return action.get();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }
}
