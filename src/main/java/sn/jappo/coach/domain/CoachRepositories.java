package sn.jappo.coach.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Dépôts des coachs indépendants (lectures publiques : coach.read). */
public final class CoachRepositories {

    private CoachRepositories() {
    }

    public interface CoachProfileRepository extends JpaRepository<CoachProfile, UUID> {
        /** Le profil de la structure active (filtre de structure). */
        Optional<CoachProfile> findFirstBy();
    }

    public interface CoachOfferRepository extends JpaRepository<CoachOffer, UUID> {
        List<CoachOffer> findAllByOrderByCreatedAtDesc();
    }

    public interface OfferSlotRepository extends JpaRepository<OfferSlot, UUID> {
        List<OfferSlot> findByOfferIdOrderByStartsAt(UUID offerId);

        List<OfferSlot> findByOfferIdInAndCancelledAtIsNullAndStartsAtAfter(Collection<UUID> offerIds, Instant after);

        Optional<OfferSlot> findByIdAndOfferId(UUID id, UUID offerId);
    }
}
