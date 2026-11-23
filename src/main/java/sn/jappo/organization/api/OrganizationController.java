package sn.jappo.organization.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.organization.api.dto.OrganizationDtos.OrganizationResponse;
import sn.jappo.organization.api.dto.OrganizationDtos.UpdateOrganizationRequest;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;

import java.util.UUID;

/** La structure active. docs/api.md, § 8.2. */
@Tag(name = "Structure")
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class OrganizationController {

    private final OrganizationService organizations;

    public OrganizationController(OrganizationService organizations) {
        this.organizations = organizations;
    }

    @Operation(summary = "Profil, fuseau et seuils d'alerte", description = "Tout membre.")
    @Authorize(Action.ORGANIZATION_VIEW)
    @GetMapping
    public OrganizationResponse get(@PathVariable UUID orgId) {
        return OrganizationResponse.of(organizations.current());
    }

    @Operation(summary = "Modifier le profil, le fuseau, les seuils", description = "Admin.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PatchMapping
    public OrganizationResponse update(@PathVariable UUID orgId, @Valid @RequestBody UpdateOrganizationRequest body) {
        return OrganizationResponse.of(organizations.update(new OrganizationService.ProfileUpdate(body.name(),
                body.description(), body.email(), body.phone(), body.website(), body.countryCode(), body.city(),
                body.timezone(), body.stalledThresholdDays(), body.reviewDelayDays())));
    }
}
