package sn.jappo.auth.app;

import sn.jappo.shared.security.MemberRole;

import java.util.List;
import java.util.UUID;

/**
 * Les structures d'une personne, pour « Mon compte » et la session : fourni par le module
 * organization (inversion de dépendance, auth ne connaît pas les modules au-dessus de lui).
 */
public interface AccountMemberships {

    /** {@code organizationType} : code du type de structure (COACH : espace d'un coach indépendant), ou null. */
    record Membership(UUID organizationId, String organizationName, String organizationSlug, UUID memberId, MemberRole role,
                      boolean organizationHasLogo, String organizationType) {
    }

    /** Ses adhésions actives, dans des structures non suspendues, par nom de structure. */
    List<Membership> activeMemberships(UUID userId);
}
