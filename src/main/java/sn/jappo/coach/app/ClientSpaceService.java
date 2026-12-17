package sn.jappo.coach.app;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.coach.domain.ClientFavorite;
import sn.jappo.coach.domain.ClientProfile;
import sn.jappo.coach.domain.CoachProfile;
import sn.jappo.coach.domain.CoachRepositories.ClientFavoriteRepository;
import sn.jappo.coach.domain.CoachRepositories.ClientProfileRepository;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.app.CoachDirectoryService.CoachItem;
import sn.jappo.coach.app.CoachDirectoryService.Filters;
import sn.jappo.coach.read.CoachReads.ClientBooking;
import sn.jappo.coach.read.ReviewReads;
import sn.jappo.shared.error.ApiException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * L'espace d'un entrepreneur inscrit, hors de toute structure (étape 46, docs/api.md § 8.22) :
 * sa fiche projet, ses réservations (retrouvées par son adresse email) et ses coachs favoris.
 */
@Service
public class ClientSpaceService {

    /** Une réservation et ce que la personne peut en faire : l'annuler avant, la noter après. */
    /** {@code payable} : en attente de paiement, place encore gardée (étape 52). */
    public record MyBooking(ClientBooking booking, Instant cancellableUntil, boolean cancellable, Integer myRating,
                            boolean reviewable, boolean payable) {
    }

    /** Pourquoi un coach est proposé : ses spécialités répondent aux besoins, au secteur, ou il est très bien noté. */
    public enum Reason { NEED, SECTOR, TOP_RATED }

    /** Un coach proposé sur l'accueil, et la raison (codes de besoin ou de secteur). */
    public record Suggestion(CoachItem coach, Reason reason, List<String> codes) {
    }

    /** Nombre de coachs proposés sur l'accueil. */
    static final int SUGGESTIONS = 6;

    /** Secteurs qui appellent une spécialité de coach en particulier. */
    private static final Map<ClientProfile.Sector, String> SECTOR_SPECIALITY = Map.of(
            ClientProfile.Sector.AGRICULTURE, "AGRIBUSINESS", ClientProfile.Sector.FOOD, "AGRIBUSINESS",
            ClientProfile.Sector.TECH, "DIGITAL", ClientProfile.Sector.FINANCE, "FINANCE");

    /** Ce que la personne envoie ; les codes inconnus sont refusés. */
    public record ProfileCommand(String projectName, String summary, String sector, String stage, List<String> needs,
                                 String city, String countryCode) {
    }

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private final ClientProfileRepository profiles;
    private final ClientFavoriteRepository favorites;
    private final CoachReads reads;
    private final ReviewReads reviews;
    private final OfferBookingService bookings;
    private final CoachDirectoryService directory;
    private final Clock clock;

    public ClientSpaceService(ClientProfileRepository profiles, ClientFavoriteRepository favorites, CoachReads reads,
                              ReviewReads reviews, OfferBookingService bookings, CoachDirectoryService directory,
                              Clock clock) {
        this.profiles = profiles;
        this.favorites = favorites;
        this.reads = reads;
        this.reviews = reviews;
        this.bookings = bookings;
        this.directory = directory;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ fiche projet

    @Transactional(readOnly = true)
    public Optional<ClientProfile> profile(UUID userId) {
        return profiles.findByUserId(userId);
    }

    /** Enregistre la fiche ; même vide, elle marque les questions d'accueil comme vues. */
    @Transactional
    public ClientProfile save(UUID userId, ProfileCommand c) {
        ClientProfile.Details details = new ClientProfile.Details(text(c.projectName()), text(c.summary()), sector(c.sector()),
                stage(c.stage()), needs(c.needs()), text(c.city()), country(c.countryCode()));
        ClientProfile profile = profiles.findByUserId(userId).orElseGet(() -> new ClientProfile(userId));
        profile.update(details, clock.instant());
        return profiles.save(profile);
    }

    // ------------------------------------------------------------------ réservations

    public List<MyBooking> bookings(UUID userId, String email) {
        Instant now = clock.instant();
        List<ClientBooking> list = reads.clientBookings(userId, address(email));
        Map<UUID, Integer> ratings = reviews.myRatings(list.stream().map(ClientBooking::id).toList());
        return list.stream().map(b -> {
            Instant until = b.startsAt().minus(OfferBookingService.CANCEL_NOTICE);
            boolean held = "CONFIRMED".equals(b.status()) && !b.slotCancelled();
            Integer rating = ratings.get(b.id());
            boolean payable = "PENDING_PAYMENT".equals(b.status()) && b.holdUntil() != null && b.holdUntil().isAfter(now)
                    && !b.slotCancelled();
            return new MyBooking(b, until, held && now.isBefore(until), rating, held && rating == null && b.endsAt().isBefore(now),
                    payable);
        }).toList();
    }

    public void cancel(UUID bookingId, UUID userId, String email) {
        bookings.cancelMine(bookingId, userId, address(email));
    }

    // ------------------------------------------------------------------ coachs proposés

    /**
     * Les coachs proposés sur l'accueil : d'abord ceux dont les spécialités répondent aux besoins de
     * la fiche projet, puis à son secteur, puis les mieux notés ; à égalité, l'ordre de l'annuaire.
     */
    public List<Suggestion> suggestions(UUID userId) {
        ClientProfile profile = profiles.findByUserId(userId).orElse(null);
        List<String> needs = profile == null ? List.of() : profile.getNeeds();
        String sectorNeed = profile == null || profile.getSector() == null ? null : SECTOR_SPECIALITY.get(profile.getSector());
        List<CoachItem> all = directory.coaches(new Filters(null, null, null, null, null, false, null));
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            CoachItem c = all.get(i);
            List<String> specialities = c.directory().coach().specialities();
            List<String> matched = needs.stream().filter(specialities::contains).toList();
            boolean sector = sectorNeed != null && specialities.contains(sectorNeed);
            boolean topRated = c.rating().count() >= 3 && c.rating().average() >= 4.5;
            int score = matched.size() * 3 + (sector ? 2 : 0) + (topRated ? 1 : 0)
                    + (c.directory().freeIntro() ? 1 : 0) + (c.directory().nextAt() != null ? 1 : 0);
            Suggestion s = !matched.isEmpty() ? new Suggestion(c, Reason.NEED, matched)
                    : sector ? new Suggestion(c, Reason.SECTOR, List.of(profile.getSector().name()))
                    : topRated ? new Suggestion(c, Reason.TOP_RATED, List.of()) : new Suggestion(c, null, List.of());
            scored.add(new Scored(s, score, i));
        }
        return scored.stream()
                .sorted(Comparator.comparingInt(Scored::score).reversed().thenComparingInt(Scored::index))
                .limit(SUGGESTIONS).map(Scored::suggestion).toList();
    }

    private record Scored(Suggestion suggestion, int score, int index) {
    }

    // ------------------------------------------------------------------ favoris

    public List<String> favorites(UUID userId) {
        return reads.favoriteSlugs(userId);
    }

    /** Les cartes de mes coachs favoris encore publiés, dans l'ordre des favoris (les plus récents d'abord). */
    public List<CoachItem> favoriteCards(UUID userId) {
        List<String> slugs = reads.favoriteSlugs(userId);
        if (slugs.isEmpty()) return List.of();
        Map<String, CoachItem> bySlug = new HashMap<>();
        for (CoachItem c : directory.coaches(new Filters(null, null, null, null, null, false, null))) {
            bySlug.put(c.directory().coach().slug(), c);
        }
        return slugs.stream().map(bySlug::get).filter(Objects::nonNull).toList();
    }

    @Transactional
    public void addFavorite(UUID userId, String coachSlug) {
        UUID profileId = reads.publishedProfileId(coachSlug).orElseThrow(ApiException::notFound);
        if (favorites.findByUserIdAndCoachProfileId(userId, profileId).isPresent()) return;
        try {
            favorites.saveAndFlush(new ClientFavorite(userId, profileId));
        } catch (DataIntegrityViolationException e) {
            // Deux clics simultanés : le favori existe déjà.
        }
    }

    @Transactional
    public void removeFavorite(UUID userId, String coachSlug) {
        reads.publishedProfileId(coachSlug)
                .flatMap(id -> favorites.findByUserIdAndCoachProfileId(userId, id))
                .ifPresent(favorites::delete);
    }

    // ------------------------------------------------------------------ interne

    private static String address(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ClientProfile.Sector sector(String code) {
        if (code == null || code.isBlank()) return null;
        try {
            return ClientProfile.Sector.valueOf(code);
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("sector", "UNKNOWN", "error.clientProfile.sector");
        }
    }

    private static ClientProfile.Stage stage(String code) {
        if (code == null || code.isBlank()) return null;
        try {
            return ClientProfile.Stage.valueOf(code);
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("stage", "UNKNOWN", "error.clientProfile.stage");
        }
    }

    private static List<CoachProfile.Speciality> needs(List<String> codes) {
        List<String> list = codes == null ? List.of() : codes.stream().distinct().toList();
        if (list.size() > ClientProfile.MAX_NEEDS) {
            throw ApiException.invalid("needs", "TOO_MANY", "error.clientProfile.needs", "max", ClientProfile.MAX_NEEDS);
        }
        List<CoachProfile.Speciality> out = new ArrayList<>();
        for (String code : list) {
            try {
                out.add(CoachProfile.Speciality.valueOf(code));
            } catch (IllegalArgumentException e) {
                throw ApiException.invalid("needs", "UNKNOWN", "error.clientProfile.need");
            }
        }
        return out;
    }

    private static String country(String code) {
        if (code == null || code.isBlank()) return null;
        String upper = code.strip().toUpperCase(Locale.ROOT);
        if (!COUNTRIES.contains(upper)) throw ApiException.invalid("countryCode", "UNKNOWN", "validation.country");
        return upper;
    }
}
