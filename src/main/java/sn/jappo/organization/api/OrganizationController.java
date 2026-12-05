package sn.jappo.organization.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.file.app.FileService;
import sn.jappo.organization.api.dto.OrganizationDtos.LogoRequest;
import sn.jappo.organization.api.dto.OrganizationDtos.OrganizationResponse;
import sn.jappo.organization.api.dto.OrganizationDtos.UpdateOrganizationRequest;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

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
                body.timezone(), body.stalledThresholdDays(), body.reviewDelayDays(), body.type(), body.foundedYear(),
                body.linkedinUrl(), body.address(), body.defaultLocale())));
    }

    @Operation(summary = "Changer le logo", description = "Admin. Image PNG, JPEG ou WebP déjà téléversée, 2 Mo au plus.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PutMapping("/logo")
    public OrganizationResponse setLogo(@PathVariable UUID orgId, @Valid @RequestBody LogoRequest body) {
        return OrganizationResponse.of(organizations.setLogo(CurrentMember.require(), body.fileId()));
    }

    @Operation(summary = "Retirer le logo", description = "Admin.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @DeleteMapping("/logo")
    public OrganizationResponse removeLogo(@PathVariable UUID orgId) {
        return OrganizationResponse.of(organizations.removeLogo());
    }

    @Operation(summary = "Logo de la structure", description = "Tout membre. Image affichée telle quelle (types d'image sûrs uniquement).")
    @Authorize(Action.ORGANIZATION_VIEW)
    @GetMapping("/logo")
    public ResponseEntity<InputStreamResource> logo(@PathVariable UUID orgId) {
        FileService.Download d = organizations.logo();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.file().getContentType()))
                .contentLength(d.file().getSizeBytes())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(CacheControl.noCache().cachePrivate())
                .body(new InputStreamResource(d.content()));
    }
}
