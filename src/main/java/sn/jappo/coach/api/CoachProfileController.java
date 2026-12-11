package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.CoachDtos.CoachProfileRequest;
import sn.jappo.coach.api.CoachDtos.CoachProfileResponse;
import sn.jappo.coach.app.CoachProfileService;
import sn.jappo.coach.domain.CoachProfile;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;

import java.util.UUID;

/** Profil public du coach, vu de son espace (étape 42). docs/api.md, § 8.17. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/coach-profile")
public class CoachProfileController {

    private final CoachProfileService profiles;

    public CoachProfileController(CoachProfileService profiles) {
        this.profiles = profiles;
    }

    @Operation(summary = "Mon profil public", description = "Admin d'un espace de coach. Brouillon proposé s'il n'existe pas encore.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping
    public CoachProfileResponse get(@PathVariable UUID orgId) {
        return CoachProfileResponse.of(profiles.mine());
    }

    @Operation(summary = "Enregistrer et publier mon profil public", description = "Admin d'un espace de coach.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PutMapping
    public CoachProfileResponse save(@PathVariable UUID orgId, @Valid @RequestBody CoachProfileRequest body) {
        CoachProfile.Details details = new CoachProfile.Details(body.slug().strip().toLowerCase(java.util.Locale.ROOT),
                blank(body.headline()), blank(body.bio()), blank(body.city()),
                body.countryCode() == null || body.countryCode().isBlank() ? null : body.countryCode().toUpperCase(java.util.Locale.ROOT),
                CoachProfileService.specialities(body.specialities()), body.languages(), body.online(), body.onsite(),
                blank(body.whatsapp()), blank(body.linkedinUrl()));
        return CoachProfileResponse.of(profiles.save(new CoachProfileService.Save(details, body.published())));
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
