package sn.jappo.coach.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.coach.domain.CoachOffer;
import sn.jappo.coach.domain.CoachRepositories.CoachOfferRepository;
import sn.jappo.coach.domain.CoachRepositories.OfferSlotRepository;
import sn.jappo.coach.domain.OfferSlot;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.file.app.FileService;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.error.ApiException;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Offres d'un coach indépendant et leurs créneaux (étape 43). Une offre naît en brouillon ; publiée,
 * elle a sa page /o/{slug}. Un créneau annulé reste visible du coach, plus du public.
 */
@Service
public class CoachOfferService {

    public static final List<String> CURRENCIES = List.of("XOF", "XAF", "KMF", "MGA", "EUR", "USD");
    public static final int MAX_SLOTS_AT_ONCE = 52;

    private final CoachOfferRepository offers;
    private final OfferSlotRepository slots;
    private final CoachReads reads;
    private final OfferBookingService bookings;
    private final OrganizationService organizations;
    private final CoverImages covers;
    private final Clock clock;

    public CoachOfferService(CoachOfferRepository offers, OfferSlotRepository slots, CoachReads reads,
                             OfferBookingService bookings, OrganizationService organizations, CoverImages covers,
                             Clock clock) {
        this.offers = offers;
        this.slots = slots;
        this.reads = reads;
        this.bookings = bookings;
        this.organizations = organizations;
        this.covers = covers;
        this.clock = clock;
    }

    /** Une offre et ses créneaux à venir (ou tous, pour la fiche). */
    public record OfferView(CoachOffer offer, List<OfferSlot> slots) {
        public long upcoming(Instant now) {
            return slots.stream().filter(s -> !s.isCancelled() && s.getStartsAt().isAfter(now)).count();
        }
    }

    @Transactional(readOnly = true)
    public List<OfferView> list() {
        coachSpace();
        List<CoachOffer> all = offers.findAllByOrderByCreatedAtDesc();
        Map<UUID, List<OfferSlot>> byOffer = slots
                .findByOfferIdInAndCancelledAtIsNullAndStartsAtAfter(all.stream().map(CoachOffer::getId).toList(), clock.instant())
                .stream().collect(Collectors.groupingBy(OfferSlot::getOfferId));
        return all.stream().map(o -> new OfferView(o, byOffer.getOrDefault(o.getId(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public OfferView get(UUID id) {
        coachSpace();
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
    }

    @Transactional
    public OfferView create(CoachOffer.Kind kind, CoachOffer.Details details) {
        coachSpace();
        check(details);
        CoachOffer offer = new CoachOffer(kind, uniqueSlug(details.title()));
        offer.update(details);
        offers.saveAndFlush(offer);
        return new OfferView(offer, List.of());
    }

    @Transactional
    public OfferView update(UUID id, CoachOffer.Details details) {
        coachSpace();
        check(details);
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        if (offer.getStatus() == CoachOffer.Status.ARCHIVED) throw ApiException.conflict("ARCHIVED", "error.offer.archived");
        offer.update(details);
        // Les créneaux à venir suivent le nombre de places, sans descendre sous les places prises.
        Instant now = clock.instant();
        List<OfferSlot> all = slots.findByOfferIdOrderByStartsAt(id);
        all.stream().filter(s -> !s.isCancelled() && s.getStartsAt().isAfter(now)).forEach(s -> s.resize(offer.getCapacity()));
        return new OfferView(offer, all);
    }

    @Transactional
    public OfferView changeStatus(UUID id, CoachOffer.Status status) {
        coachSpace();
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        offer.changeStatus(status, clock.instant());
        return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
    }

    /** Image de couverture : une photo déjà téléversée par le coach. */
    @Transactional
    public OfferView setCover(CurrentMember current, UUID id, UUID fileId) {
        coachSpace();
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        offer.setCover(covers.claim(current, fileId).getId());
        offers.flush();
        return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
    }

    @Transactional
    public OfferView removeCover(UUID id) {
        coachSpace();
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        offer.setCover(null);
        offers.flush();
        return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
    }

    @Transactional(readOnly = true)
    public FileService.Download cover(UUID id) {
        coachSpace();
        return covers.open(offers.findById(id).orElseThrow(ApiException::notFound).getCoverFileId());
    }

    /** La couverture d'une offre publiée, pour le public. */
    public FileService.Download publicCover(String slug) {
        CoachReads.PublicOffer offer = reads.publishedOffer(slug).orElseThrow(ApiException::notFound);
        return covers.openPublic(offer.organizationId(), offer.coverFileId());
    }

    /** Ajoute des créneaux ; la fin vient de la durée de l'offre. Un même début n'est pas doublé. */
    @Transactional
    public OfferView addSlots(UUID id, List<Instant> starts) {
        coachSpace();
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        if (offer.getStatus() == CoachOffer.Status.ARCHIVED) throw ApiException.conflict("ARCHIVED", "error.offer.archived");
        if (starts.isEmpty() || starts.size() > MAX_SLOTS_AT_ONCE) {
            throw ApiException.invalid("startsAt", "COUNT", "error.offer.slotCount", "max", MAX_SLOTS_AT_ONCE);
        }
        Instant now = clock.instant();
        List<OfferSlot> existing = slots.findByOfferIdOrderByStartsAt(id);
        HashSet<Instant> taken = existing.stream().filter(s -> !s.isCancelled()).map(OfferSlot::getStartsAt)
                .collect(Collectors.toCollection(HashSet::new));
        for (Instant start : starts.stream().distinct().sorted().toList()) {
            if (!start.isAfter(now)) throw ApiException.invalid("startsAt", "PAST", "error.offer.slotPast");
            if (!taken.add(start)) continue;
            slots.save(new OfferSlot(id, start, start.plus(Duration.ofMinutes(offer.getDurationMinutes())), offer.getCapacity()));
        }
        slots.flush();
        return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
    }

    /** Retire un créneau : supprimé s'il n'a jamais eu de réservation, annulé sinon (les inscrits sont prévenus). */
    @Transactional
    public OfferView cancelSlot(UUID id, UUID slotId) {
        coachSpace();
        CoachOffer offer = offers.findById(id).orElseThrow(ApiException::notFound);
        OfferSlot slot = slots.findByIdAndOfferId(slotId, id).orElseThrow(ApiException::notFound);
        if (slot.isCancelled()) return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
        if (!bookings.hasBookings(slotId)) {
            slots.delete(slot);
            slots.flush();
        } else {
            slot.cancel(clock.instant());
            slots.flush();
            bookings.cancelSlot(offer, slot);
        }
        return new OfferView(offer, slots.findByOfferIdOrderByStartsAt(id));
    }

    private void check(CoachOffer.Details d) {
        if (!CURRENCIES.contains(d.currency())) throw ApiException.invalid("currency", "UNKNOWN", "error.offer.currency");
        if (!d.online() && d.location() == null) throw ApiException.invalid("location", "REQUIRED", "error.offer.location");
    }

    private void coachSpace() {
        if (!organizations.current().isCoachSpace()) throw ApiException.notFound();
    }

    private String uniqueSlug(String title) {
        String base = Normalizer.normalize(title, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (base.length() < 3) base = "offre-" + base;
        base = base.substring(0, Math.min(base.length(), 60)).replaceAll("-$", "");
        String slug = base;
        for (int i = 2; reads.offerSlugTaken(slug); i++) slug = base + "-" + i;
        return slug;
    }

    /** Page publique d'une offre : l'offre publiée et ses créneaux à venir. */
    public record PublicOfferPage(CoachReads.PublicOffer offer, List<CoachReads.PublicSlot> slots) {
    }

    public PublicOfferPage publicOffer(String slug) {
        CoachReads.PublicOffer offer = reads.publishedOffer(slug).orElseThrow(ApiException::notFound);
        return new PublicOfferPage(offer, reads.upcomingSlots(slug, clock.instant()));
    }

    /** Offres publiées d'un coach et, pour chacune, la prochaine date où il reste de la place. */
    public record PublicOfferItem(CoachReads.PublicOffer offer, Instant nextAt) {
    }

    public List<PublicOfferItem> publicOffers(UUID organizationId) {
        Map<String, Instant> next = reads.nextSlots(organizationId, clock.instant());
        return reads.publishedOffers(organizationId).stream()
                .map(o -> new PublicOfferItem(o, next.get(o.slug()))).toList();
    }
}
