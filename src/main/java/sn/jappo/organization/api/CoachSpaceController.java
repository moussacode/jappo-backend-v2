package sn.jappo.organization.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.organization.api.dto.OrganizationDtos.CoachSpaceRequest;
import sn.jappo.organization.api.dto.OrganizationDtos.CoachSpaceResponse;
import sn.jappo.organization.app.CoachSpaceService;
import sn.jappo.organization.domain.Organization;
import sn.jappo.shared.security.CurrentUser;

/** Espace d'un coach indépendant (étape 41). docs/api.md, § 8.16. */
@Tag(name = "Coachs indépendants")
@RestController
public class CoachSpaceController {

    private final CoachSpaceService spaces;

    public CoachSpaceController(CoachSpaceService spaces) {
        this.spaces = spaces;
    }

    @Operation(summary = "Créer mon espace de coach indépendant", description = "Une structure de type COACH dont je suis l'admin ; 409 si j'en ai déjà une.")
    @PostMapping("/api/v1/coach-space")
    @ResponseStatus(HttpStatus.CREATED)
    public CoachSpaceResponse create(@Valid @RequestBody CoachSpaceRequest body) {
        Organization created = spaces.create(CurrentUser.require().id(), body.name());
        return new CoachSpaceResponse(created.getId(), created.getSlug());
    }
}
