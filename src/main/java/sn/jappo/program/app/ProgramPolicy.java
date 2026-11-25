package sn.jappo.program.app;

import org.springframework.stereotype.Component;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.program.domain.Program;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

/**
 * Politique d'accès du module Programmes (docs/produit.md, § 6.12) : tout admin et tout coach
 * voient les programmes ; seuls l'admin et les coachs éditeurs du programme modifient son contenu.
 */
@Component
public class ProgramPolicy {

    public boolean canEditContent(CurrentMember member, Program program) {
        return member.is(MemberRole.ADMIN) || (member.is(MemberRole.FACILITATOR) && program.isEditor(member.memberId()));
    }

    /** Le coach voit le programme mais n'a pas le droit d'agir : 403 (et non 404). */
    public void checkCanEditContent(CurrentMember member, Program program) {
        if (!canEditContent(member, program)) {
            throw ApiException.forbidden("Seuls l'admin et les coachs éditeurs de ce programme peuvent modifier son contenu.");
        }
    }
}
