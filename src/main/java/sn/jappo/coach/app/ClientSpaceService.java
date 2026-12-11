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
import sn.jappo.coach.read.CoachReads.ClientBooking;
import sn.jappo.shared.error.ApiException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * L'espace d'un entrepreneur inscrit, hors de toute structure (étape 46, docs/api.md § 8.22) :
 * sa fiche projet, ses réservations (retrouvées par son adresse email) et ses coachs favoris.
 */
@Service
public class ClientSpaceService {

    /** Une réservation et ce que la personne peut en faire. */
    public record MyBooking(ClientBooking booking, Instant cancellableUntil, boolean cancellable) {
    }

    /** Ce que la personne envoie ; les codes inconnus sont refusés. */
    public record ProfileCommand(String projectName, String summary, String sector, String stage, List<String> needs,
                                 String city, String countryCode) {
    }

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private final ClientProfileRepository profiles;
    private final ClientFavoriteRepository favorites;
    private final CoachReads reads;
    private final OfferBookingService bookings;
    private final Clock clock;

    public ClientSpaceService(ClientProfileRepository profiles, ClientFavoriteRepository favorites, CoachReads reads,
                              OfferBookingService bookings, Clock clock) {
        this.profiles = profiles;
        this.favorites = favorites;
        this.reads = reads;
        this.bookings = bookings;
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

    public List<MyBooking> bookings(String email) {
        Instant now = clock.instant();
        return reads.clientBookings(address(email)).stream().map(b -> {
            Instant until = b.startsAt().minus(OfferBookingService.CANCEL_NOTICE);
            boolean cancellable = "CONFIRMED".equals(b.status()) && !b.slotCancelled() && now.isBefore(until);
            return new MyBooking(b, until, cancellable);
        }).toList();
    }

    public void cancel(UUID bookingId, String email) {
        bookings.cancelMine(bookingId, address(email));
    }

    // ------------------------------------------------------------------ favoris

    public List<String> favorites(UUID userId) {
        return reads.favoriteSlugs(userId);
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
