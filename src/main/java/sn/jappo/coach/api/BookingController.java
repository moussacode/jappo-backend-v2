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
import sn.jappo.coach.api.BookingDtos.PayRequest;
import sn.jappo.coach.api.BookingDtos.PaymentResponse;
import sn.jappo.coach.app.BookingPaymentService;
import sn.jappo.coach.app.OfferBookingService;
import sn.jappo.coach.domain.OfferBooking;
import sn.jappo.shared.security.AuthUser;
import sn.jappo.shared.security.CurrentUser;

import java.util.UUID;

/**
 * Réserver avec son compte, puis payer (étape 52). Droits : toute personne connectée ; le compte se
 * crée au besoin dans la réservation (POST /auth/quick-signup). docs/api.md, § 8.19 et § 8.25.
 */
@Tag(name = "Coachs indépendants")
@RestController
public class BookingController {

    private final OfferBookingService bookings;
    private final BookingPaymentService payments;

    public BookingController(OfferBookingService bookings, BookingPaymentService payments) {
        this.bookings = bookings;
        this.payments = payments;
    }

    @Operation(summary = "Réserver une date", description = "Avec l'adresse du compte. Gratuite : CONFIRMED ; payante : "
            + "PENDING_PAYMENT, place gardée jusqu'à holdUntil (une réservation en attente pour cette date est reprise). "
            + "409 SLOT_FULL, SLOT_UNAVAILABLE ou ALREADY_BOOKED. Même idempotencyKey : la même réservation.")
    @PostMapping("/api/v1/offers/{slug}/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    public BookingResponse book(@PathVariable String slug, @Valid @RequestBody BookingRequest body, HttpServletRequest request) {
        AuthUser me = CurrentUser.require();
        return BookingResponse.of(bookings.book(slug, body.slotId(), me.id(),
                new OfferBooking.Booker(body.name(), me.email(), body.phone(), body.note(), body.locale()),
                body.idempotencyKey(), request.getRemoteAddr()));
    }

    @Operation(summary = "Payer une de mes réservations", description = "Démarre le paiement ; l'issue arrive ensuite "
            + "(GET /me/payments/{id}). 409 ALREADY_PAID, NOT_PAYABLE ou HOLD_EXPIRED ; 422 si le téléphone manque en mobile money.")
    @PostMapping("/api/v1/me/bookings/{id}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse pay(@PathVariable UUID id, @Valid @RequestBody PayRequest body) {
        AuthUser me = CurrentUser.require();
        return PaymentResponse.of(payments.pay(id, me.id(), me.email(), body.method(), body.phone(), body.idempotencyKey()));
    }

    @Operation(summary = "Où en est un de mes paiements", description = "PENDING tant que la personne n'a pas validé sur son téléphone.")
    @GetMapping("/api/v1/me/payments/{id}")
    public PaymentResponse payment(@PathVariable UUID id) {
        AuthUser me = CurrentUser.require();
        return PaymentResponse.of(payments.status(id, me.id(), me.email()));
    }
}
