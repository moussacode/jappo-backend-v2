package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.OfferDtos.PublicOfferResponse;
import sn.jappo.coach.app.CoachOfferService;

/** Page publique d'une offre, sans compte (étape 43). docs/api.md, § 8.18. */
@Tag(name = "Coachs indépendants")
@RestController
public class PublicOfferController {

    private final CoachOfferService offers;

    public PublicOfferController(CoachOfferService offers) {
        this.offers = offers;
    }

    @Operation(summary = "Une offre publiée et ses créneaux à venir", description = "Public. 404 si non publiée.")
    @GetMapping("/api/v1/public/offers/{slug}")
    public PublicOfferResponse get(@PathVariable String slug) {
        return PublicOfferResponse.of(offers.publicOffer(slug));
    }

    @Operation(summary = "Image de couverture d'une offre publiée", description = "Public. 404 sans image.")
    @GetMapping("/api/v1/public/offers/{slug}/cover")
    public ResponseEntity<InputStreamResource> cover(@PathVariable String slug) {
        return Images.publicImage(offers.publicCover(slug));
    }
}
