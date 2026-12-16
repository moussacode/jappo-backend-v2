package sn.jappo.coach.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.coach.domain.CoachOffer;
import sn.jappo.coach.domain.CoachProfile;
import sn.jappo.coach.domain.CoachRepositories.CoachOfferRepository;
import sn.jappo.coach.domain.CoachRepositories.CoachProfileRepository;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.read.CoachReads.DirectoryCoach;
import sn.jappo.coach.read.CoachReads.PublicCoach;
import sn.jappo.coach.read.CoachReads.PublicOffer;
import sn.jappo.coach.read.ReviewReads;
import sn.jappo.coach.read.ReviewReads.Rating;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.tenant.TenantContext;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Annuaire « Trouver un coach » (étape 45) : les coachs publiés et toutes leurs offres, filtrés en
 * mémoire (quelques centaines au plus). Et, pour la console de la plateforme, masquer un profil ou
 * une offre. docs/api.md, § 8.20.
 */
@Service
public class CoachDirectoryService {

    /** Filtres de l'annuaire ; null : pas de filtre. */
    public record Filters(String q, String speciality, String language, String country, String format, boolean free,
                          String kind) {
    }

    public record OfferItem(PublicOffer offer, PublicCoach coach, Instant nextAt, Rating rating) {
    }

    /** Un coach de l'annuaire et sa note. */
    public record CoachItem(DirectoryCoach directory, Rating rating) {
    }

    /**
     * L'ordre de l'annuaire : d'abord ceux qu'on peut réserver (une offre, une date à venir), puis les
     * mieux notés (la note compte d'autant plus qu'elle repose sur des avis), puis les plus récents.
     */
    static final Comparator<CoachItem> RANKING = Comparator
            .comparing((CoachItem c) -> c.directory().offers() > 0).reversed()
            .thenComparing((CoachItem c) -> c.directory().nextAt() != null, Comparator.reverseOrder())
            .thenComparing((CoachItem c) -> c.rating().average() * Math.min(c.rating().count(), 10), Comparator.reverseOrder())
            .thenComparing((CoachItem c) -> c.directory().publishedAt(), Comparator.reverseOrder());

    private final CoachReads reads;
    private final ReviewReads reviews;
    private final CoachProfileRepository profiles;
    private final CoachOfferRepository offers;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public CoachDirectoryService(CoachReads reads, ReviewReads reviews, CoachProfileRepository profiles,
                                 CoachOfferRepository offers, PlatformTransactionManager transactionManager, Clock clock) {
        this.reads = reads;
        this.reviews = reviews;
        this.profiles = profiles;
        this.offers = offers;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public List<CoachItem> coaches(Filters f) {
        String q = fold(f.q());
        Map<UUID, Rating> ratings = reviews.ratings();
        return reads.directory(clock.instant()).stream()
                .filter(d -> coachMatches(d.coach(), f))
                .filter(d -> !f.free() || d.hasFree())
                .filter(d -> q == null || fold(String.join(" ", nz(d.coach().firstName()), nz(d.coach().lastName()),
                        nz(d.coach().activityName()), nz(d.coach().headline()), nz(d.coach().bio()), nz(d.coach().city()))).contains(q))
                .map(d -> new CoachItem(d, ratings.getOrDefault(d.coach().organizationId(), Rating.NONE)))
                .sorted(RANKING)
                .toList();
    }

    public List<OfferItem> offers(Filters f) {
        Instant now = clock.instant();
        Map<UUID, PublicCoach> coaches = reads.publishedCoachesByOrganization(now);
        Map<String, Instant> next = reads.allNextSlots(now);
        Map<UUID, Rating> ratings = reviews.ratings();
        String q = fold(f.q());
        return reads.allPublishedOffers().stream()
                .map(o -> new OfferItem(o, coaches.get(o.organizationId()), next.get(o.slug()),
                        ratings.getOrDefault(o.organizationId(), Rating.NONE)))
                // Le coach doit avoir une page publiée : l'annuaire mène toujours à quelqu'un.
                .filter(i -> i.coach() != null && coachMatches(i.coach(), new Filters(null, f.speciality(), f.language(), f.country(), null, false, null)))
                .filter(i -> f.kind() == null || f.kind().equals(i.offer().kind()))
                .filter(i -> f.format() == null || ("ONLINE".equals(f.format()) ? i.offer().online() : !i.offer().online()))
                .filter(i -> !f.free() || i.offer().priceAmount() == null)
                .filter(i -> q == null || fold(String.join(" ", i.offer().title(), nz(i.offer().summary()),
                        nz(i.offer().description()), nz(i.coach().firstName()), nz(i.coach().lastName()))).contains(q))
                // Les offres avec une date à venir d'abord, la plus proche en tête.
                .sorted((a, b) -> a.nextAt() == null ? (b.nextAt() == null ? 0 : 1) : b.nextAt() == null ? -1 : a.nextAt().compareTo(b.nextAt()))
                .toList();
    }

    // ------------------------------------------------------------------ à la une, agenda, preuves (étape 51)

    /** Un coach à la une et ce qu'il a déjà fait. */
    public record FeaturedItem(CoachItem coach, CoachReads.CoachProof proof) {
    }

    /** Coachs à la une, choisis par l'équipe de la plateforme ; vide la plupart du temps. */
    public List<FeaturedItem> featured() {
        Instant now = clock.instant();
        List<String> slugs = reads.featuredSlugs(now);
        if (slugs.isEmpty()) return List.of();
        Map<String, CoachItem> bySlug = new java.util.HashMap<>();
        for (CoachItem c : coaches(new Filters(null, null, null, null, null, false, null))) bySlug.put(c.directory().coach().slug(), c);
        return slugs.stream().map(bySlug::get).filter(java.util.Objects::nonNull)
                .map(c -> new FeaturedItem(c, reads.proof(c.directory().coach().organizationId(), now))).toList();
    }

    /** Une date de l'agenda : la date, et l'offre (avec son coach) qu'elle porte. */
    public record AgendaItem(CoachReads.AgendaSlot slot, OfferItem offer) {
    }

    /**
     * Agenda de l'annuaire, façon billetterie : les dates à venir des ateliers et des programmes,
     * dans l'ordre. Mêmes filtres que les offres (kind : WORKSHOP ou PROGRAM).
     */
    public List<AgendaItem> agenda(Filters f) {
        Map<String, OfferItem> bySlug = new java.util.HashMap<>();
        for (OfferItem o : offers(f)) bySlug.put(o.offer().slug(), o);
        return reads.agendaSlots(clock.instant()).stream()
                .filter(s -> bySlug.containsKey(s.offerSlug()))
                .map(s -> new AgendaItem(s, bySlug.get(s.offerSlug())))
                .toList();
    }

    /** Ce qu'un coach publié a déjà fait sur JAPPO (sa page). */
    public CoachReads.CoachProof proof(UUID organizationId) {
        return reads.proof(organizationId, clock.instant());
    }

    /** Durée maximale d'une mise à la une. */
    static final java.time.Duration MAX_FEATURE = java.time.Duration.ofDays(92);

    /** Console : met un profil à la une jusqu'à `until` (null : retire) ; rend son adresse pour le journal. */
    public String setProfileFeatured(UUID profileId, Instant until) {
        Instant now = clock.instant();
        if (until != null && (!until.isAfter(now) || until.isAfter(now.plus(MAX_FEATURE)))) {
            throw ApiException.invalid("until", "FEATURED_UNTIL", "error.platform.featuredUntil");
        }
        UUID organizationId = reads.profileOrganization(profileId).orElseThrow(ApiException::notFound);
        return TenantContext.callAs(organizationId, () -> transaction.execute(status -> {
            CoachProfile profile = profiles.findById(profileId).orElseThrow(ApiException::notFound);
            profile.setFeatured(until, now);
            return profile.getSlug();
        }));
    }

    // ------------------------------------------------------------------ console de la plateforme

    /** Masque ou rétablit un profil ; rend son adresse pour le journal. */
    public String setProfileHidden(UUID profileId, boolean hidden) {
        UUID organizationId = reads.profileOrganization(profileId).orElseThrow(ApiException::notFound);
        return TenantContext.callAs(organizationId, () -> transaction.execute(status -> {
            CoachProfile profile = profiles.findById(profileId).orElseThrow(ApiException::notFound);
            profile.setHidden(hidden, clock.instant());
            return profile.getSlug();
        }));
    }

    public String setOfferHidden(UUID offerId, boolean hidden) {
        UUID organizationId = reads.offerOrganization(offerId).orElseThrow(ApiException::notFound);
        return TenantContext.callAs(organizationId, () -> transaction.execute(status -> {
            CoachOffer offer = offers.findById(offerId).orElseThrow(ApiException::notFound);
            offer.setHidden(hidden, clock.instant());
            return offer.getTitle();
        }));
    }

    // ------------------------------------------------------------------ interne

    private static boolean coachMatches(PublicCoach c, Filters f) {
        if (f.speciality() != null && !c.specialities().contains(f.speciality())) return false;
        if (f.language() != null && !c.languages().contains(f.language())) return false;
        if (f.country() != null && !f.country().equalsIgnoreCase(nz(c.countryCode()))) return false;
        if ("ONLINE".equals(f.format()) && !c.online()) return false;
        return !"ONSITE".equals(f.format()) || c.onsite();
    }

    /** Minuscules, sans accents : « Thiès » se trouve avec « thies ». */
    private static String fold(String text) {
        if (text == null || text.isBlank()) return null;
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).strip();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
