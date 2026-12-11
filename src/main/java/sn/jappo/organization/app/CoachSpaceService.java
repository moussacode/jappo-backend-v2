package sn.jappo.organization.app;

import org.springframework.stereotype.Service;
import sn.jappo.auth.app.MeService;
import sn.jappo.organization.domain.Organization;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.MemberRole;

import java.util.UUID;

/**
 * Espace d'un coach indépendant pour une personne déjà inscrite (coach dans une structure, par
 * exemple) : une structure de type COACH dont elle est l'admin. Une seule par personne.
 */
@Service
public class CoachSpaceService {

    private final MeService me;
    private final OrganizationService organizations;

    public CoachSpaceService(MeService me, OrganizationService organizations) {
        this.me = me;
        this.organizations = organizations;
    }

    public Organization create(UUID userId, String name) {
        MeService.Me person = me.me(userId);
        boolean hasOne = person.memberships().stream()
                .anyMatch(m -> m.role() == MemberRole.ADMIN && Organization.Type.COACH.name().equals(m.organizationType()));
        if (hasOne) throw ApiException.conflict("COACH_SPACE_EXISTS", "error.coachSpace.exists");
        String spaceName = SignupService.coachSpaceName(name, person.user().getFirstName(), person.user().getLastName());
        return organizations.createWithAdmin(spaceName, Organization.Type.COACH, userId);
    }
}
