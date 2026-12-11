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
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.tenant.TenantContext;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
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

    public record OfferItem(PublicOffer offer, PublicCoach coach, Instant nextAt) {
    }

    private final CoachReads reads;
    private final CoachProfileRepository profiles;
    private final CoachOfferRepository offers;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public CoachDirectoryService(CoachReads reads, CoachProfileRepository profiles, CoachOfferRepository offers,
                                 PlatformTransactionManager transactionManager, Clock clock) {
        this.reads = reads;
        this.profiles = profiles;
        this.offers = offers;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public List<DirectoryCoach> coaches(Filters f) {
        String q = fold(f.q());
        return reads.directory(clock.instant()).stream()
                .filter(d -> coachMatches(d.coach(), f))
                .filter(d -> !f.free() || d.hasFree())
                .filter(d -> q == null || fold(String.join(" ", nz(d.coach().firstName()), nz(d.coach().lastName()),
                        nz(d.coach().activityName()), nz(d.coach().headline()), nz(d.coach().bio()), nz(d.coach().city()))).contains(q))
                .toList();
    }

    public List<OfferItem> offers(Filters f) {
        Instant now = clock.instant();
        Map<UUID, PublicCoach> coaches = reads.publishedCoachesByOrganization(now);
        Map<String, Instant> next = reads.allNextSlots(now);
        String q = fold(f.q());
        return reads.allPublishedOffers().stream()
                .map(o -> new OfferItem(o, coaches.get(o.organizationId()), next.get(o.slug())))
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
