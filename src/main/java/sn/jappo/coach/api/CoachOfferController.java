package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.OfferDtos.OfferRequest;
import sn.jappo.coach.api.OfferDtos.OfferResponse;
import sn.jappo.coach.api.OfferDtos.SlotsRequest;
import sn.jappo.coach.api.OfferDtos.StatusRequest;
import sn.jappo.coach.api.BookingDtos.CoachBookingResponse;
import sn.jappo.coach.app.CoachOfferService;
import sn.jappo.coach.app.OfferBookingService;
import sn.jappo.coach.domain.CoachOffer;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.web.Items;

import java.time.Clock;
import java.util.Locale;
import java.util.UUID;

/** Offres et créneaux du coach, dans son espace (étape 43). docs/api.md, § 8.18. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/offers")
public class CoachOfferController {

    private final CoachOfferService offers;
    private final OfferBookingService bookings;
    private final Clock clock;

    public CoachOfferController(CoachOfferService offers, OfferBookingService bookings, Clock clock) {
        this.offers = offers;
        this.bookings = bookings;
        this.clock = clock;
    }

    @Operation(summary = "Mes offres", description = "Admin d'un espace de coach. Sans les créneaux, avec leur nombre à venir.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping
    public Items<OfferResponse> list(@PathVariable UUID orgId) {
        return new Items<>(offers.list().stream().map(v -> OfferResponse.of(v, clock.instant(), false)).toList());
    }

    @Operation(summary = "Créer une offre", description = "En brouillon.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OfferResponse create(@PathVariable UUID orgId, @Valid @RequestBody OfferRequest body) {
        if (body.kind() == null) throw ApiException.invalid("kind", "REQUIRED", "error.offer.kind");
        return OfferResponse.of(offers.create(body.kind(), details(body)), clock.instant(), true);
    }

    @Operation(summary = "Une offre et tous ses créneaux")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping("/{offerId}")
    public OfferResponse get(@PathVariable UUID orgId, @PathVariable UUID offerId) {
        return OfferResponse.of(offers.get(offerId), clock.instant(), true);
    }

    @Operation(summary = "Modifier une offre", description = "Le type ne change pas.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PutMapping("/{offerId}")
    public OfferResponse update(@PathVariable UUID orgId, @PathVariable UUID offerId, @Valid @RequestBody OfferRequest body) {
        return OfferResponse.of(offers.update(offerId, details(body)), clock.instant(), true);
    }

    @Operation(summary = "Publier, repasser en brouillon ou archiver")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PutMapping("/{offerId}/status")
    public OfferResponse status(@PathVariable UUID orgId, @PathVariable UUID offerId, @Valid @RequestBody StatusRequest body) {
        return OfferResponse.of(offers.changeStatus(offerId, body.status()), clock.instant(), true);
    }

    @Operation(summary = "Changer l'image de couverture", description = "Photo PNG, JPEG ou WebP déjà téléversée, 3 Mo au plus.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PutMapping("/{offerId}/cover")
    public OfferResponse setCover(@PathVariable UUID orgId, @PathVariable UUID offerId, @Valid @RequestBody OfferDtos.CoverRequest body) {
        return OfferResponse.of(offers.setCover(CurrentMember.require(), offerId, body.fileId()), clock.instant(), true);
    }

    @Operation(summary = "Retirer l'image de couverture", description = "La page montre alors une illustration selon le type.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @DeleteMapping("/{offerId}/cover")
    public OfferResponse removeCover(@PathVariable UUID orgId, @PathVariable UUID offerId) {
        return OfferResponse.of(offers.removeCover(offerId), clock.instant(), true);
    }

    @Operation(summary = "Image de couverture", description = "Vue du coach, même en brouillon.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping("/{offerId}/cover")
    public ResponseEntity<InputStreamResource> cover(@PathVariable UUID orgId, @PathVariable UUID offerId) {
        return Images.privateImage(offers.cover(offerId));
    }

    @Operation(summary = "Ajouter des créneaux", description = "Dates de début (UTC), 52 au plus ; la fin vient de la durée.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @PostMapping("/{offerId}/slots")
    public OfferResponse addSlots(@PathVariable UUID orgId, @PathVariable UUID offerId, @Valid @RequestBody SlotsRequest body) {
        return OfferResponse.of(offers.addSlots(offerId, body.startsAt()), clock.instant(), true);
    }

    @Operation(summary = "Retirer un créneau", description = "Supprimé s'il est vide, annulé sinon.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @DeleteMapping("/{offerId}/slots/{slotId}")
    public OfferResponse removeSlot(@PathVariable UUID orgId, @PathVariable UUID offerId, @PathVariable UUID slotId) {
        return OfferResponse.of(offers.cancelSlot(offerId, slotId), clock.instant(), true);
    }

    @Operation(summary = "Réservations d'une offre", description = "Les plus récentes d'abord, annulées comprises.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @GetMapping("/{offerId}/bookings")
    public Items<CoachBookingResponse> bookings(@PathVariable UUID orgId, @PathVariable UUID offerId) {
        return new Items<>(bookings.list(offerId).stream().map(CoachBookingResponse::of).toList());
    }

    @Operation(summary = "Retirer une réservation", description = "La place se libère ; la personne est prévenue par email.")
    @Authorize(Action.ORGANIZATION_UPDATE)
    @DeleteMapping("/{offerId}/bookings/{bookingId}")
    public CoachBookingResponse cancelBooking(@PathVariable UUID orgId, @PathVariable UUID offerId, @PathVariable UUID bookingId) {
        return CoachBookingResponse.of(bookings.cancelByCoach(offerId, bookingId));
    }

    private static CoachOffer.Details details(OfferRequest b) {
        return new CoachOffer.Details(b.title().strip(), blank(b.summary()), blank(b.description()), b.online(),
                blank(b.location()), b.durationMinutes(), b.priceAmount() == null || b.priceAmount() == 0 ? null : b.priceAmount(),
                b.currency().toUpperCase(Locale.ROOT), b.capacity());
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
