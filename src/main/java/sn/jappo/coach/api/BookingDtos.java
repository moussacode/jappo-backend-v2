package sn.jappo.coach.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.coach.app.BookingPaymentService.PaymentView;
import sn.jappo.coach.app.OfferBookingService.BookingView;
import sn.jappo.coach.domain.BookingPayment;
import sn.jappo.coach.app.OfferBookingService.CoachBooking;
import sn.jappo.coach.domain.OfferBooking;

import java.time.Instant;
import java.util.UUID;

/** Réservations des créneaux d'une offre (docs/api.md, § 8.19). */
public final class BookingDtos {

    private BookingDtos() {
    }

    /**
     * Réserver avec son compte : l'adresse est celle du compte. La clé est tirée par le navigateur à
     * l'ouverture du formulaire : un double envoi ne réserve qu'une fois.
     */
    public record BookingRequest(
            @NotNull UUID slotId,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 20) String phone,
            @Size(max = 500) String note,
            @Size(max = 10) String locale,
            @NotBlank @Size(min = 8, max = 64) String idempotencyKey) {
    }

    public record CancelRequest(@NotBlank @Size(max = 200) String token) {
    }

    /** Payer une réservation : le téléphone est obligatoire en mobile money. */
    public record PayRequest(@NotNull BookingPayment.Method method, @Size(max = 20) String phone,
                             @NotBlank @Size(min = 8, max = 64) String idempotencyKey) {
    }

    /** Où en est un paiement ; {@code failureCode} quand il a échoué (DECLINED…). */
    public record PaymentResponse(UUID id, String status, String failureCode, String method, int amount, String currency,
                                  UUID bookingId, String bookingStatus, Instant holdUntil) {
        static PaymentResponse of(PaymentView v) {
            return new PaymentResponse(v.id(), v.status().name(), v.failureCode(), v.method().name(), v.amount(), v.currency(),
                    v.bookingId(), v.bookingStatus().name(), v.holdUntil());
        }
    }

    /** Vue de la personne ; {@code cancelToken} seulement juste après la réservation. */
    public record BookingResponse(UUID id, String status, String cancelledBy, String name, String email, String offerSlug,
                                  String offerTitle, String kind, boolean online, String location, Instant startsAt,
                                  Instant endsAt, Instant cancellableUntil, boolean cancellable, String coachName,
                                  String cancelToken, Integer amount, String currency, Instant holdUntil, Instant paidAt) {
        static BookingResponse of(BookingView v) {
            return new BookingResponse(v.id(), v.status().name(), v.cancelledBy() == null ? null : v.cancelledBy().name(),
                    v.name(), v.email(), v.offerSlug(), v.offerTitle(), v.kind().name(), v.online(), v.location(),
                    v.startsAt(), v.endsAt(), v.cancellableUntil(), v.cancellable(), v.coachName(), v.cancelToken(),
                    v.amount(), v.currency(), v.holdUntil(), v.paidAt());
        }
    }

    /** Une réservation vue du coach. */
    public record CoachBookingResponse(UUID id, UUID slotId, Instant startsAt, String name, String email, String phone,
                                       String note, String status, String cancelledBy, Instant createdAt,
                                       Integer amount, String currency, Instant paidAt) {
        static CoachBookingResponse of(CoachBooking c) {
            OfferBooking b = c.booking();
            return new CoachBookingResponse(b.getId(), b.getSlotId(), c.startsAt(), b.getName(), b.getEmail(), b.getPhone(),
                    b.getNote(), b.getStatus().name(), b.getCancelledBy() == null ? null : b.getCancelledBy().name(),
                    b.getCreatedAt(), b.getAmount(), b.getCurrency(), b.getPaidAt());
        }
    }
}
