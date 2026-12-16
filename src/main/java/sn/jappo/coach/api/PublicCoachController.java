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
import sn.jappo.coach.app.CoachReviewService;
import sn.jappo.coach.read.ReviewReads.PublicReview;
import sn.jappo.file.app.FileService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Page publique d'un coach, sans compte (étape 42). docs/api.md, § 8.17. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/public/coaches/{slug}")
public class PublicCoachController {

    private final CoachProfileService profiles;
    private final CoachOfferService offers;
    private final CoachReviewService reviews;
    private final sn.jappo.coach.app.CoachDirectoryService directory;

    public PublicCoachController(CoachProfileService profiles, CoachOfferService offers, CoachReviewService reviews,
                                 sn.jappo.coach.app.CoachDirectoryService directory) {
        this.profiles = profiles;
        this.offers = offers;
        this.reviews = reviews;
        this.directory = directory;
    }

    /** Un avis public : prénom et initiale, jamais l'adresse. */
    public record ReviewItem(UUID id, String author, int rating, String comment, Instant at, String offerTitle) {
        static ReviewItem of(PublicReview r) {
            return new ReviewItem(r.id(), (r.firstName() + " " + r.lastInitial()).strip(), r.rating(), r.comment(), r.at(), r.offerTitle());
        }
    }

    /** La note d'un coach (null sans avis) et ses derniers avis. */
    public record ReviewsResponse(Double average, int count, List<ReviewItem> items) {
    }

    @Operation(summary = "Avis sur un coach", description = "Public. La note moyenne et les 30 derniers avis visibles.")
    @GetMapping("/reviews")
    public ReviewsResponse reviews(@PathVariable String slug) {
        CoachReviewService.CoachReviews r = reviews.forCoach(slug);
        return new ReviewsResponse(r.rating().count() == 0 ? null : r.rating().average(), r.rating().count(),
                r.reviews().stream().map(ReviewItem::of).toList());
    }

    @Operation(summary = "Profil public d'un coach", description = "Public. 404 si non publié ou masqué. "
            + "proof : dates passées avec du monde, personnes accueillies, publié depuis.")
    @GetMapping
    public PublicCoachResponse get(@PathVariable String slug) {
        var coach = profiles.published(slug);
        return PublicCoachResponse.of(coach, offers.publicOffers(coach.organizationId()).stream()
                .map(OfferDtos.PublicOfferResponse::of).toList(), directory.proof(coach.organizationId()));
    }

    @Operation(summary = "Image de couverture du coach", description = "Public. 404 sans image.")
    @GetMapping("/cover")
    public ResponseEntity<InputStreamResource> cover(@PathVariable String slug) {
        return Images.publicImage(profiles.publicCover(slug));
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
