package sn.jappo.organization.app;

import org.springframework.stereotype.Component;
import sn.jappo.organization.domain.Invitation;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Politique d'accès du module Structure : les règles qui dépendent de l'objet, après le
 * contrôle de rôle de la route (@Authorize). Référence : docs/produit.md, § 6.10 et 6.12.
 */
@Component
public class OrganizationPolicy {

    /**
     * L'admin invite tout le monde ; un coach n'invite que des entrepreneurs, dans une de ses
     * cohortes (vérifiée ensuite par le module Cohortes).
     */
    public void checkCanInvite(CurrentMember member, MemberRole role, UUID cohortId) {
        if (member.is(MemberRole.ADMIN)) return;
        if (member.is(MemberRole.FACILITATOR) && role == MemberRole.PARTICIPANT && cohortId != null) return;
        throw ApiException.forbidden(role == MemberRole.PARTICIPANT
                ? "Un coach invite des entrepreneurs depuis l'une de ses cohortes."
                : "Un coach ne peut inviter que des entrepreneurs.");
    }

    /** Renvoyer ou annuler : l'admin, ou la personne qui a invité. */
    public void checkCanManage(CurrentMember member, Invitation invitation) {
        if (member.is(MemberRole.ADMIN) || invitation.getInvitedByMemberId().equals(member.memberId())) return;
        throw ApiException.forbidden("Seuls l'admin et la personne qui a invité peuvent modifier cette invitation.");
    }

    /**
     * Rôles visibles dans la liste des membres. Le coach voit l'équipe (admins et coachs) ;
     * les entrepreneurs de ses cohortes s'ajouteront avec le module des cohortes.
     */
    public Set<MemberRole> visibleRoles(CurrentMember member) {
        return member.is(MemberRole.ADMIN)
                ? EnumSet.allOf(MemberRole.class)
                : EnumSet.of(MemberRole.ADMIN, MemberRole.FACILITATOR);
    }

    /** L'admin voit toutes les invitations ; un coach, celles qu'il a envoyées. */
    public boolean seesAllInvitations(CurrentMember member) {
        return member.is(MemberRole.ADMIN);
    }
}
