package sn.jappo.coach.app;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.coach.domain.BookingPayment;
import sn.jappo.coach.domain.CoachOffer;
import sn.jappo.coach.domain.CoachRepositories.BookingPaymentRepository;
import sn.jappo.coach.domain.CoachRepositories.CoachOfferRepository;
import sn.jappo.coach.domain.CoachRepositories.OfferBookingRepository;
import sn.jappo.coach.domain.CoachRepositories.OfferSlotRepository;
import sn.jappo.coach.domain.OfferBooking;
import sn.jappo.coach.domain.OfferSlot;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Moment;
import sn.jappo.shared.i18n.Text;
import sn.jappo.shared.mail.MailText;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.SecureTokens;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Réservations des créneaux d'une offre (étape 44), comme sur une billetterie : on choisit une date,
 * puis on réserve avec son compte (étape 52, créé au besoin dans la réservation). La place se prend
 * de façon atomique ; un double envoi du formulaire (même clé) ne réserve qu'une fois. Une offre
 * payante garde la place {@link #HOLD} le temps de payer ({@link BookingPaymentService}). On annule
 * avec le lien reçu par email, jusqu'à 24 h avant le début. docs/api.md, § 8.19.
 */
@Service
public class OfferBookingService {

    /** On annule soi-même jusqu'à 24 h avant le début. */
    public static final Duration CANCEL_NOTICE = Duration.ofHours(24);
    /** Le temps de payer une réservation payante ; la place est ensuite rendue. */
    public static final Duration HOLD = Duration.ofMinutes(10);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{8,20}$");
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    /** Ce que la personne voit de sa réservation (confirmation, lien d'annulation). */
    public record BookingView(UUID id, OfferBooking.Status status, OfferBooking.CancelledBy cancelledBy, String name,
                              String email, String offerSlug, String offerTitle, CoachOffer.Kind kind, boolean online,
                              String location, Instant startsAt, Instant endsAt, Instant cancellableUntil,
                              boolean cancellable, String coachName, String locale, String cancelToken,
                              Integer amount, String currency, Instant holdUntil, Instant paidAt, UUID userId) {
    }

    /** Une réservation vue du coach, avec la date du créneau. */
    public record CoachBooking(OfferBooking booking, Instant startsAt) {
    }

    private final OfferBookingRepository bookings;
    private final BookingPaymentRepository payments;
    private final OfferSlotRepository slots;
    private final CoachOfferRepository offers;
    private final CoachReads reads;
    private final OrganizationService organizations;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final AppProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private sn.jappo.shared.security.VerificationLinks verificationLinks;

    @org.springframework.beans.factory.annotation.Autowired
    void setVerificationLinks(sn.jappo.shared.security.VerificationLinks verificationLinks) {
        this.verificationLinks = verificationLinks;
    }

    public OfferBookingService(OfferBookingRepository bookings, BookingPaymentRepository payments, OfferSlotRepository slots, CoachOfferRepository offers,
                               CoachReads reads, OrganizationService organizations, Mailer mailer, RateLimiter rateLimiter,
                               AppProperties properties, PlatformTransactionManager transactionManager, Clock clock) {
        this.bookings = bookings;
        this.payments = payments;
        this.slots = slots;
        this.offers = offers;
        this.reads = reads;
        this.organizations = organizations;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ la personne (avec son compte)

    /**
     * Réserve une place avec son compte (l'adresse est celle du compte). Gratuite, la réservation est
     * confirmée ; payante, elle attend son paiement, et une réservation déjà en attente pour cette date
     * est reprise telle quelle. Le secret d'annulation n'est rendu qu'à la confirmation.
     */
    public BookingView book(String offerSlug, UUID slotId, UUID userId, OfferBooking.Booker raw, String idempotencyKey,
                            String rateKey) {
        rateLimiter.check("offer-booking:" + rateKey, 20, Duration.ofHours(1));
        if (idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw ApiException.invalid("idempotencyKey", "INVALID", "error.booking.key");
        }
        OfferBooking.Booker booker = clean(raw);
        CoachReads.PublicOffer published = reads.publishedOffer(offerSlug).orElseThrow(ApiException::notFound);
        UUID organizationId = published.organizationId();
        String token = SecureTokens.generate();
        BookingView view;
        try {
            view = inSpace(organizationId, () -> {
                var replay = bookings.findByIdempotencyKey(idempotencyKey);
                if (replay.isPresent()) return view(replay.get(), null);
                CoachOffer offer = offers.findBySlug(offerSlug).orElseThrow(ApiException::notFound);
                OfferSlot slot = slots.findByIdAndOfferId(slotId, offer.getId()).orElseThrow(ApiException::notFound);
                Instant now = clock.instant();
                if (slot.isCancelled() || !slot.getStartsAt().isAfter(now)) {
                    throw ApiException.conflict("SLOT_UNAVAILABLE", "error.booking.slotUnavailable");
                }
                if (bookings.existsBySlotIdAndEmailAndStatus(slotId, booker.email(), OfferBooking.Status.CONFIRMED)) {
                    throw ApiException.conflict("ALREADY_BOOKED", "error.booking.already");
                }
                var pending = bookings.findFirstBySlotIdAndEmailAndStatus(slotId, booker.email(), OfferBooking.Status.PENDING_PAYMENT);
                if (pending.isPresent() && pending.get().getHoldUntil().isAfter(now)) return view(pending.get(), null);
                if (slots.takeSeat(slotId, now) == 0) throw ApiException.conflict("SLOT_FULL", "error.booking.full");
                OfferBooking booking = bookings.saveAndFlush(new OfferBooking(offer.getId(), slotId, userId, booker,
                        idempotencyKey, SecureTokens.hash(token), offer.getPriceAmount(), offer.getCurrency(), now.plus(HOLD)));
                return view(booking, booking.isConfirmed() ? token : null);
            });
        } catch (DataIntegrityViolationException e) {
            // Deux envois simultanés du même formulaire : le second rend la réservation du premier.
            view = inSpace(organizationId, () -> bookings.findByIdempotencyKey(idempotencyKey)
                    .map(b -> view(b, null)).orElseThrow(() -> e));
        }
        if (view.cancelToken() != null) sendConfirmation(organizationId, view);
        return view;
    }

    /** La réservation derrière un lien d'annulation. */
    public BookingView byToken(String token) {
        CoachReads.BookingRef ref = ref(token);
        return inSpace(ref.organizationId(), () -> view(bookings.findById(ref.id()).orElseThrow(ApiException::notFound), null));
    }

    /** Annulation par la personne, jusqu'à 24 h avant ; la place se libère. */
    public BookingView cancelByToken(String token) {
        rateLimiter.check("offer-booking-cancel:" + SecureTokens.hash(token == null ? "" : token), 10, Duration.ofHours(1));
        return cancelByBooker(ref(token));
    }

    /** Annulation depuis l'espace de la personne inscrite : une de ses réservations (CoachReads.MINE). */
    public BookingView cancelMine(UUID bookingId, UUID userId, String email) {
        rateLimiter.check("offer-booking-cancel:" + email, 20, Duration.ofHours(1));
        String address = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        return cancelByBooker(reads.myBooking(bookingId, userId, address).orElseThrow(ApiException::notFound));
    }

    private BookingView cancelByBooker(CoachReads.BookingRef ref) {
        BookingView view = inSpace(ref.organizationId(), () -> {
            OfferBooking booking = bookings.findById(ref.id()).orElseThrow(ApiException::notFound);
            if (booking.isPendingPayment()) {
                // Pas encore payée : on rend la place tout de suite, sans délai à respecter.
                booking.cancel(OfferBooking.CancelledBy.BOOKER, clock.instant());
                bookings.flush();
                slots.releaseSeat(booking.getSlotId());
                return view(booking, null);
            }
            if (!booking.isConfirmed()) return view(booking, null);
            OfferSlot slot = slots.findById(booking.getSlotId()).orElseThrow(ApiException::notFound);
            if (!clock.instant().isBefore(slot.getStartsAt().minus(CANCEL_NOTICE))) {
                throw ApiException.conflict("TOO_LATE", "error.booking.tooLate");
            }
            booking.cancel(OfferBooking.CancelledBy.BOOKER, clock.instant());
            bookings.flush();
            slots.releaseSeat(slot.getId());
            refundDue(booking);
            return view(booking, null);
        });
        if (view.cancelledBy() == OfferBooking.CancelledBy.BOOKER && wasConfirmed(view.amount(), view.paidAt())) {
            notifyCoachOfCancellation(ref.organizationId(), view);
        }
        return view;
    }

    // ------------------------------------------------------------------ pour le coach (dans son espace)

    @Transactional(readOnly = true)
    public List<CoachBooking> list(UUID offerId) {
        coachSpace();
        offers.findById(offerId).orElseThrow(ApiException::notFound);
        Map<UUID, Instant> starts = slots.findByOfferIdOrderByStartsAt(offerId).stream()
                .collect(Collectors.toMap(OfferSlot::getId, OfferSlot::getStartsAt));
        // Le coach voit les réservations confirmées ou annulées, pas les paiements en cours ni abandonnés.
        return bookings.findByOfferIdOrderByCreatedAtDesc(offerId).stream()
                .filter(b -> b.isConfirmed()
                        || b.getStatus() == OfferBooking.Status.CANCELLED && wasConfirmed(b.getAmount(), b.getPaidAt()))
                .map(b -> new CoachBooking(b, starts.get(b.getSlotId()))).toList();
    }

    /** Le coach retire une réservation : la place se libère, la personne est prévenue. */
    @Transactional
    public CoachBooking cancelByCoach(UUID offerId, UUID bookingId) {
        coachSpace();
        CoachOffer offer = offers.findById(offerId).orElseThrow(ApiException::notFound);
        OfferBooking booking = bookings.findByIdAndOfferId(bookingId, offerId).orElseThrow(ApiException::notFound);
        OfferSlot slot = slots.findById(booking.getSlotId()).orElseThrow(ApiException::notFound);
        if (booking.cancel(OfferBooking.CancelledBy.COACH, clock.instant())) {
            bookings.flush();
            refundDue(booking);
            if (!slot.isCancelled()) slots.releaseSeat(slot.getId());
            UUID organizationId = booking.getOrganizationId();
            List<BookingView> toWarn = List.of(view(booking, offer, slot, null));
            afterCommit(() -> toWarn.forEach(v -> sendCancelledByCoach(organizationId, v)));
        }
        return new CoachBooking(booking, slot.getStartsAt());
    }

    /** Un créneau annulé par le coach : ses réservations le sont aussi, chaque personne est prévenue. */
    void cancelSlot(CoachOffer offer, OfferSlot slot) {
        Instant now = clock.instant();
        List<BookingView> toWarn = new ArrayList<>();
        for (OfferBooking booking : bookings.findBySlotIdAndStatus(slot.getId(), OfferBooking.Status.CONFIRMED)) {
            booking.cancel(OfferBooking.CancelledBy.COACH, now);
            refundDue(booking);
            toWarn.add(view(booking, offer, slot, null));
        }
        // Les paiements pas encore faits s'arrêtent là ; personne n'a rien payé, on ne prévient pas.
        bookings.findBySlotIdAndStatus(slot.getId(), OfferBooking.Status.PENDING_PAYMENT)
                .forEach(b -> b.cancel(OfferBooking.CancelledBy.COACH, now));
        bookings.flush();
        UUID organizationId = offer.getOrganizationId();
        afterCommit(() -> toWarn.forEach(v -> sendCancelledByCoach(organizationId, v)));
    }

    /** Un créneau sans aucune réservation, même annulée, peut disparaître. */
    boolean hasBookings(UUID slotId) {
        return bookings.existsBySlotId(slotId);
    }

    /** Une réservation payée puis annulée : son paiement est à rembourser (étape 54). */
    private void refundDue(OfferBooking booking) {
        if (!booking.isPaid()) return;
        payments.findByBookingIdAndStatus(booking.getId(), BookingPayment.Status.SUCCEEDED).forEach(BookingPayment::markRefundDue);
    }

    // ------------------------------------------------------------------ emails

    /** Après un paiement réussi (BookingPaymentService) : la confirmation, avec le reçu, et le coach prévenu. */
    void sendPaidConfirmation(UUID organizationId, BookingView v, String paymentRef) {
        sendConfirmation(organizationId, v, paymentRef, true);
    }

    /**
     * Adresse du compte corrigée (faute de frappe) : la confirmation repart à la nouvelle, avec un
     * nouveau lien d'annulation ; le coach n'est pas prévenu une seconde fois.
     */
    void resendConfirmation(UUID organizationId, UUID bookingId) {
        String token = SecureTokens.generate();
        record Resend(BookingView view, String paymentRef) {
        }
        // Appelée après la validation d'une autre transaction : la sienne, toute neuve.
        TransactionTemplate fresh = new TransactionTemplate(transaction.getTransactionManager());
        fresh.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        Resend resend = TenantContext.callAs(organizationId, () -> fresh.execute(status -> {
            OfferBooking booking = bookings.findById(bookingId).orElse(null);
            if (booking == null || !booking.isConfirmed()) return null;
            booking.renewCancelToken(SecureTokens.hash(token));
            String ref = payments.findByBookingIdAndStatus(bookingId, BookingPayment.Status.SUCCEEDED).stream()
                    .map(BookingPayment::getProviderRef).findFirst().orElse(null);
            return new Resend(view(bookings.save(booking), token), ref);
        }));
        if (resend != null) sendConfirmation(organizationId, resend.view(), resend.paymentRef(), false);
    }

    private void sendConfirmation(UUID organizationId, BookingView v) {
        sendConfirmation(organizationId, v, null, true);
    }

    private void sendConfirmation(UUID organizationId, BookingView v, String paymentRef, boolean notifyCoach) {
        CoachReads.CoachContact coach = reads.coachContact(organizationId).orElse(null);
        ZoneId zone = zone(coach);
        String lang = langOf(v);
        Moment when = Moment.of(v.startsAt(), zone, "dayTime");
        Text where = v.online() ? Text.of("mail.booking.online") : Text.of("mail.booking.place", "place", v.location());
        // Adresse du compte pas encore vérifiée : le billet porte le lien (on l'ouvre forcément).
        String link = v.userId() == null ? null : verificationLinks.verificationLink(v.userId());
        String verify = link == null ? null : Messages.in(lang, "mail.booking.verify", "link", link);
        if (paymentRef == null) {
            mailer.send(v.email(), Messages.in(lang, "mail.booking.subject", "title", v.offerTitle()),
                    MailText.bodyWith(lang, v.name(), verify, "mail.booking.body", "coach", v.coachName(), "title", v.offerTitle(),
                            "when", when, "where", where, "url", properties.frontendUrl(), "token", v.cancelToken()));
        } else {
            mailer.send(v.email(), Messages.in(lang, "mail.booking.subject", "title", v.offerTitle()),
                    MailText.bodyWith(lang, v.name(), verify, "mail.booking.paidBody", "coach", v.coachName(), "title", v.offerTitle(),
                            "when", when, "where", where, "url", properties.frontendUrl(), "token", v.cancelToken(),
                            "amount", Money.label(v.amount(), v.currency(), lang), "ref", paymentRef));
        }
        if (coach == null || !notifyCoach) return;
        String coachLang = Languages.orDefault(coach.locale());
        mailer.send(coach.email(), Messages.in(coachLang, "mail.booking.coachNew.subject", "title", v.offerTitle()),
                MailText.body(coachLang, coach.firstName(), "mail.booking.coachNew.body", "name", v.name(), "email", v.email(),
                        "title", v.offerTitle(), "when", when, "url", properties.frontendUrl()));
    }

    private void notifyCoachOfCancellation(UUID organizationId, BookingView v) {
        CoachReads.CoachContact coach = reads.coachContact(organizationId).orElse(null);
        if (coach == null) return;
        String lang = Languages.orDefault(coach.locale());
        mailer.send(coach.email(), Messages.in(lang, "mail.booking.coachCancelled.subject", "title", v.offerTitle()),
                MailText.body(lang, coach.firstName(), "mail.booking.coachCancelled.body", "name", v.name(),
                        "title", v.offerTitle(), "when", Moment.of(v.startsAt(), zone(coach), "dayTime")));
    }

    private void sendCancelledByCoach(UUID organizationId, BookingView v) {
        CoachReads.CoachContact coach = reads.coachContact(organizationId).orElse(null);
        String lang = langOf(v);
        mailer.send(v.email(), Messages.in(lang, "mail.booking.cancelled.subject", "title", v.offerTitle()),
                MailText.body(lang, v.name(), "mail.booking.cancelled.body", "coach", v.coachName(), "title", v.offerTitle(),
                        "when", Moment.of(v.startsAt(), zone(coach), "dayTime"), "url", properties.frontendUrl(),
                        "slug", v.offerSlug()));
    }

    // ------------------------------------------------------------------ interne

    BookingView view(OfferBooking booking, String token) {
        CoachOffer offer = offers.findById(booking.getOfferId()).orElseThrow(ApiException::notFound);
        OfferSlot slot = slots.findById(booking.getSlotId()).orElseThrow(ApiException::notFound);
        return view(booking, offer, slot, token);
    }

    private BookingView view(OfferBooking b, CoachOffer offer, OfferSlot slot, String token) {
        Instant until = slot.getStartsAt().minus(CANCEL_NOTICE);
        String coachName = reads.coachContact(offer.getOrganizationId())
                .map(c -> (nz(c.firstName()) + " " + nz(c.lastName())).strip()).orElse("");
        return new BookingView(b.getId(), b.getStatus(), b.getCancelledBy(), b.getName(), b.getEmail(), offer.getSlug(),
                offer.getTitle(), offer.getKind(), offer.isOnline(), offer.getLocation(), slot.getStartsAt(), slot.getEndsAt(),
                until, b.isConfirmed() && clock.instant().isBefore(until), coachName, b.getLocale(), token,
                b.getAmount(), b.getCurrency(), b.getHoldUntil(), b.getPaidAt(), b.getUserId());
    }

    OfferBooking.Booker clean(OfferBooking.Booker raw) {
        String name = raw.name() == null ? "" : raw.name().strip();
        if (name.isEmpty() || name.length() > 120) throw ApiException.invalid("name", "REQUIRED", "error.booking.name");
        String email = raw.email() == null ? "" : raw.email().strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw ApiException.invalid("email", "EMAIL_INVALID", "error.booking.email");
        }
        String phone = raw.phone() == null || raw.phone().isBlank() ? null : raw.phone().strip();
        if (phone != null && !PHONE.matcher(phone).matches()) throw ApiException.invalid("phone", "INVALID", "error.booking.phone");
        String note = raw.note() == null || raw.note().isBlank() ? null : raw.note().strip();
        if (note != null && note.length() > 500) throw ApiException.invalid("note", "TOO_LONG", "error.booking.note", "max", 500);
        return new OfferBooking.Booker(name, email, phone, note, raw.locale() == null ? Languages.current() : Languages.orDefault(Languages.normalize(raw.locale())));
    }

    private CoachReads.BookingRef ref(String token) {
        if (token == null || token.isBlank()) throw ApiException.notFound();
        return reads.bookingByToken(SecureTokens.hash(token)).orElseThrow(ApiException::notFound);
    }

    /** Dans l'espace du coach, dans une transaction. */
    <T> T inSpace(UUID organizationId, java.util.function.Supplier<T> work) {
        return TenantContext.callAs(organizationId, () -> transaction.execute(status -> work.get()));
    }

    private void coachSpace() {
        if (!organizations.current().isCoachSpace()) throw ApiException.notFound();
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

    /** Gratuite, ou payée : la réservation a bien été confirmée un jour (pas un paiement abandonné). */
    private static boolean wasConfirmed(Integer amount, Instant paidAt) {
        return amount == null || paidAt != null;
    }

    private static ZoneId zone(CoachReads.CoachContact coach) {
        return coach == null || coach.timezone() == null ? ZoneId.of("Africa/Dakar") : ZoneId.of(coach.timezone());
    }

    private static String langOf(BookingView v) {
        return Languages.orDefault(v.locale());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
