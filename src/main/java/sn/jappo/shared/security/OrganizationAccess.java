package sn.jappo.shared.security;

import java.util.Optional;
import java.util.UUID;

/**
 * Les adhésions, vues par la sécurité : fourni par le module organization (inversion de
 * dépendance, la base commune ne connaît pas les modules au-dessus d'elle).
 */
public interface OrganizationAccess {

    /** Le membre actif de cette personne dans la structure déjà fixée (TenantContext). */
    Optional<CurrentMember> activeMember(UUID userId, UUID organizationId);

    /** Structure suspendue, ou introuvable. */
    boolean isUnavailable(UUID organizationId);
}
