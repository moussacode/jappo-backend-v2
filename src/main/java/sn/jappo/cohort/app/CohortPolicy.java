package sn.jappo.cohort.app;

import org.springframework.stereotype.Component;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

/**
 * Politique d'accès du module Cohortes (docs/produit.md, § 6.12) : l'admin voit et gère toutes
 * les cohortes ; un coach ne voit que celles dont il est coach (les autres : 404, comme si elles
 * n'existaient pas) et y suit les projets ; l'entrepreneur passe par Mon parcours.
 */
@Component
public class CohortPolicy {

    public boolean canSee(CurrentMember member, Cohort cohort) {
        return member.is(MemberRole.ADMIN) || (member.is(MemberRole.FACILITATOR) && cohort.hasFacilitator(member.memberId()));
    }

    public void checkCanSee(CurrentMember member, Cohort cohort) {
        if (!canSee(member, cohort)) throw ApiException.notFound();
    }

    public void checkIsAdmin(CurrentMember member) {
        if (!member.is(MemberRole.ADMIN)) {
            throw ApiException.forbidden("Seul l'admin peut faire cette action sur une cohorte.");
        }
    }
}
