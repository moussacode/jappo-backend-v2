package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.BookingDtos.BookingResponse;
import sn.jappo.coach.api.BookingDtos.CancelRequest;
import sn.jappo.coach.app.OfferBookingService;

/**
 * Une réservation par le lien reçu par email, et son annulation, sans se connecter (étape 44).
 * Réserver demande un compte depuis l'étape 52 : {@link BookingController}. docs/api.md, § 8.19.
 */
@Tag(name = "Coachs indépendants")
@RestController
public class PublicBookingController {

    private final OfferBookingService bookings;

    public PublicBookingController(OfferBookingService bookings) {
        this.bookings = bookings;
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
