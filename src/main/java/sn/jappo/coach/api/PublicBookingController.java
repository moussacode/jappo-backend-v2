package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.BookingDtos.BookingRequest;
import sn.jappo.coach.api.BookingDtos.BookingResponse;
import sn.jappo.coach.api.BookingDtos.CancelRequest;
import sn.jappo.coach.app.OfferBookingService;
import sn.jappo.coach.domain.OfferBooking;

/** Réserver une date d'une offre, sans compte, puis l'annuler par son lien (étape 44). docs/api.md, § 8.19. */
@Tag(name = "Coachs indépendants")
@RestController
public class PublicBookingController {

    private final OfferBookingService bookings;

    public PublicBookingController(OfferBookingService bookings) {
        this.bookings = bookings;
    }

    @Operation(summary = "Réserver une date", description = "Public. 409 SLOT_FULL, SLOT_UNAVAILABLE ou ALREADY_BOOKED. "
            + "Même idempotencyKey : la même réservation, sans nouveau secret.")
    @PostMapping("/api/v1/public/offers/{slug}/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    public BookingResponse book(@PathVariable String slug, @Valid @RequestBody BookingRequest body, HttpServletRequest request) {
        return BookingResponse.of(bookings.book(slug, body.slotId(),
                new OfferBooking.Booker(body.name(), body.email(), body.phone(), body.note(), body.locale()),
                body.idempotencyKey(), request.getRemoteAddr()));
    }

    @Operation(summary = "Une réservation, par son lien d'annulation", description = "Public.")
    @GetMapping("/api/v1/public/bookings/{token}")
    public BookingResponse get(@PathVariable String token) {
        return BookingResponse.of(bookings.byToken(token));
    }

    @Operation(summary = "Annuler sa réservation", description = "Public, jusqu'à 24 h avant le début ; 409 TOO_LATE ensuite.")
    @PostMapping("/api/v1/public/bookings/cancel")
    public BookingResponse cancel(@Valid @RequestBody CancelRequest body) {
        return BookingResponse.of(bookings.cancelByToken(body.token()));
    }
}
