package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.CoachDtos.PublicCoachResponse;
import sn.jappo.coach.app.CoachOfferService;
import sn.jappo.coach.app.CoachProfileService;
import sn.jappo.file.app.FileService;

import java.time.Duration;

/** Page publique d'un coach, sans compte (étape 42). docs/api.md, § 8.17. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/public/coaches/{slug}")
public class PublicCoachController {

    private final CoachProfileService profiles;
    private final CoachOfferService offers;

    public PublicCoachController(CoachProfileService profiles, CoachOfferService offers) {
        this.profiles = profiles;
        this.offers = offers;
    }

    @Operation(summary = "Profil public d'un coach", description = "Public. 404 si non publié ou masqué.")
    @GetMapping
    public PublicCoachResponse get(@PathVariable String slug) {
        var coach = profiles.published(slug);
        return PublicCoachResponse.of(coach, offers.publicOffers(coach.organizationId()).stream()
                .map(OfferDtos.PublicOfferResponse::of).toList());
    }

    @Operation(summary = "Photo du coach", description = "Public. Le logo de son espace.")
    @GetMapping("/photo")
    public ResponseEntity<InputStreamResource> photo(@PathVariable String slug) {
        FileService.Download d = profiles.photo(slug);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.file().getContentType()))
                .contentLength(d.file().getSizeBytes())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .body(new InputStreamResource(d.content()));
    }
}
