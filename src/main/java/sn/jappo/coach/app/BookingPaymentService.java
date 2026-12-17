package sn.jappo.coach.app;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.jappo.coach.domain.BookingPayment;
import sn.jappo.coach.domain.CoachRepositories.BookingPaymentRepository;
import sn.jappo.coach.domain.CoachRepositories.OfferBookingRepository;
import sn.jappo.coach.domain.CoachRepositories.OfferSlotRepository;
import sn.jappo.coach.domain.OfferBooking;
import sn.jappo.coach.payment.PaymentProvider;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.read.PaymentReads;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.SecureTokens;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Paiement d'une réservation (étape 52). La personne choisit son moyen de paiement ; le prestataire
 * annonce l'issue plus tard ({@link #settle}), une seule fois prise en compte même si elle arrive deux
 * fois. Réussi : la réservation est confirmée, l'email part avec le reçu. Les montants viennent
 * toujours de la réservation, jamais du navigateur. docs/api.md, § 8.25.
 */
@Service
public class BookingPaymentService {

    /** Le temps laissé pour valider sur son téléphone : la place reste gardée pendant ce temps. */
    public static final Duration CONFIRMING = Duration.ofMinutes(5);
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{8,20}$");
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    /** Où en est un paiement, et sa réservation. */
    public record PaymentView(UUID id, BookingPayment.Status status, String failureCode, BookingPayment.Method method,
                              int amount, String currency, UUID bookingId, OfferBooking.Status bookingStatus,
                              Instant holdUntil) {
    }

    private final OfferBookingService bookingService;
    private final OfferBookingRepository bookings;
    private final BookingPaymentRepository payments;
    private final OfferSlotRepository slots;
    private final CoachReads reads;
    private final PaymentReads paymentReads;
    private final PaymentProvider provider;
    private final RateLimiter rateLimiter;
    private final Clock clock;

    public BookingPaymentService(OfferBookingService bookingService, OfferBookingRepository bookings,
                                 BookingPaymentRepository payments, OfferSlotRepository slots, CoachReads reads,
                                 PaymentReads paymentReads, PaymentProvider provider, RateLimiter rateLimiter, Clock clock) {
        this.bookingService = bookingService;
        this.bookings = bookings;
        this.payments = payments;
        this.slots = slots;
        this.reads = reads;
        this.paymentReads = paymentReads;
        this.provider = provider;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    /**
     * Démarre le paiement d'une de mes réservations en attente. Un paiement déjà en cours est rendu tel
     * quel (pas deux demandes sur le téléphone). 409 ALREADY_PAID, HOLD_EXPIRED ou NOT_PAYABLE.
     */
    public PaymentView pay(UUID bookingId, UUID userId, String email, BookingPayment.Method method, String rawPhone, String idempotencyKey) {
        String address = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        rateLimiter.check("booking-payment:" + address, 20, Duration.ofHours(1));
        if (idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw ApiException.invalid("idempotencyKey", "INVALID", "error.booking.key");
        }
        if (method == null) throw ApiException.invalid("method", "REQUIRED", "error.payment.method");
        String phone = rawPhone == null || rawPhone.isBlank() ? null : rawPhone.strip();
        if (method == BookingPayment.Method.MOBILE_MONEY && (phone == null || !PHONE.matcher(phone).matches())) {
            throw ApiException.invalid("phone", "INVALID", "error.payment.phone");
        }
        CoachReads.BookingRef ref = reads.myBooking(bookingId, userId, address).orElseThrow(ApiException::notFound);
        try {
            return bookingService.inSpace(ref.organizationId(), () -> start(ref.id(), method, phone, idempotencyKey));
        } catch (DataIntegrityViolationException e) {
            // Deux envois simultanés avec la même clé : le second rend le paiement du premier.
            return bookingService.inSpace(ref.organizationId(), () -> payments.findByIdempotencyKey(idempotencyKey)
                    .map(this::view).orElseThrow(() -> e));
        }
    }

    private PaymentView start(UUID bookingId, BookingPayment.Method method, String phone, String idempotencyKey) {
        var replay = payments.findByIdempotencyKey(idempotencyKey);
        if (replay.isPresent()) return view(replay.get());
        OfferBooking booking = bookings.findById(bookingId).orElseThrow(ApiException::notFound);
        Instant now = clock.instant();
        if (booking.isConfirmed() && booking.isPaid()) throw ApiException.conflict("ALREADY_PAID", "error.payment.alreadyPaid");
        if (!booking.isPendingPayment()) throw ApiException.conflict("NOT_PAYABLE", "error.payment.notPayable");
        var pending = payments.findByBookingIdAndStatus(bookingId, BookingPayment.Status.PENDING);
        if (!pending.isEmpty()) return view(pending.getFirst());
        if (!booking.getHoldUntil().isAfter(now)) throw ApiException.conflict("HOLD_EXPIRED", "error.payment.holdExpired");
        PaymentProvider.Started started = provider.start(new PaymentProvider.StartRequest(booking.getAmount(),
                booking.getCurrency(), method, phone, "JAPPO"));
        BookingPayment payment = payments.saveAndFlush(new BookingPayment(bookingId, provider.name(), started.providerRef(),
                method, phone, booking.getAmount(), booking.getCurrency(), idempotencyKey));
        booking.keepUntil(now.plus(CONFIRMING));
        return view(payment, booking);
    }

    /** Où en est un de mes paiements (l'écran demande toutes les deux secondes). */
    public PaymentView status(UUID paymentId, UUID userId, String email) {
        String address = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        PaymentReads.PaymentRef ref = paymentReads.myPayment(paymentId, userId, address).orElseThrow(ApiException::notFound);
        return bookingService.inSpace(ref.organizationId(), () -> view(payments.findById(ref.id()).orElseThrow(ApiException::notFound)));
    }

    /**
     * L'issue annoncée par le prestataire. Prise en compte une seule fois. Réussi alors que la place a
     * été rendue entre-temps : on la reprend s'il en reste, sinon le paiement est à rembourser.
     */
    public void settle(String providerName, String providerRef, boolean succeeded, String failureCode) {
        PaymentReads.PaymentRef ref = paymentReads.byProviderRef(providerName, providerRef).orElse(null);
        if (ref == null) return;
        Confirmed confirmed = bookingService.inSpace(ref.organizationId(), () -> {
            BookingPayment payment = payments.findById(ref.id()).orElseThrow();
            Instant now = clock.instant();
            if (!payment.settle(succeeded, failureCode, now) || !succeeded) return null;
            payments.flush();
            OfferBooking booking = bookings.findById(payment.getBookingId()).orElseThrow();
            if (booking.getStatus() == OfferBooking.Status.EXPIRED) {
                // takeSeat vide le contexte : on relit la réservation et le paiement ensuite.
                boolean seat = slots.takeSeat(booking.getSlotId(), now) == 1;
                booking = bookings.findById(payment.getBookingId()).orElseThrow();
                if (!seat) {
                    payments.findById(ref.id()).orElseThrow().markRefundDue();
                    return null;
                }
            } else if (!booking.isPendingPayment()) {
                // Annulée pendant le paiement : rien à confirmer, l'argent est à rendre.
                payment.markRefundDue();
                return null;
            }
            String token = SecureTokens.generate();
            booking.markPaid(now, SecureTokens.hash(token));
            bookings.flush();
            return new Confirmed(bookingService.view(booking, token), providerRef);
        });
        if (confirmed != null) afterCommit(() -> bookingService.sendPaidConfirmation(ref.organizationId(), confirmed.view(), confirmed.ref()));
    }

    private record Confirmed(OfferBookingService.BookingView view, String ref) {
    }

    /** Rend les places gardées dont le délai est passé sans paiement (tâche planifiée). */
    public int expireHolds() {
        int done = 0;
        for (PaymentReads.HeldBooking held : paymentReads.expiredHolds(clock.instant())) {
            Boolean expired = bookingService.inSpace(held.organizationId(), () -> {
                OfferBooking booking = bookings.findById(held.id()).orElse(null);
                if (booking == null || !booking.expire()) return false;
                bookings.flush();
                slots.releaseSeat(booking.getSlotId());
                return true;
            });
            if (Boolean.TRUE.equals(expired)) done++;
        }
        return done;
    }

    private PaymentView view(BookingPayment p) {
        return view(p, bookings.findById(p.getBookingId()).orElseThrow());
    }

    private PaymentView view(BookingPayment p, OfferBooking b) {
        return new PaymentView(p.getId(), p.getStatus(), p.getFailureCode(), p.getMethod(), p.getAmount(), p.getCurrency(),
                b.getId(), b.getStatus(), b.getHoldUntil());
    }

    private static void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }
}
