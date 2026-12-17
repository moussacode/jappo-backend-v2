package sn.jappo.coach.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

        Optional<CoachOffer> findBySlug(String slug);
    }

    public interface OfferSlotRepository extends JpaRepository<OfferSlot, UUID> {
        List<OfferSlot> findByOfferIdOrderByStartsAt(UUID offerId);

        List<OfferSlot> findByOfferIdInAndCancelledAtIsNullAndStartsAtAfter(Collection<UUID> offerIds, Instant after);

        Optional<OfferSlot> findByIdAndOfferId(UUID id, UUID offerId);

        /** Prend une place, s'il en reste et que le créneau est encore ouvert : 1 si c'est fait, 0 sinon. */
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("""
                UPDATE OfferSlot s SET s.seatsTaken = s.seatsTaken + 1
                WHERE s.id = :id AND s.seatsTaken < s.capacity AND s.cancelledAt IS NULL AND s.startsAt > :now
                """)
        int takeSeat(@Param("id") UUID id, @Param("now") Instant now);

        /** Rend une place. */
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE OfferSlot s SET s.seatsTaken = s.seatsTaken - 1 WHERE s.id = :id AND s.seatsTaken > 0")
        int releaseSeat(@Param("id") UUID id);
    }

    public interface OfferBookingRepository extends JpaRepository<OfferBooking, UUID> {
        Optional<OfferBooking> findByIdempotencyKey(String key);

        Optional<OfferBooking> findByCancelTokenHash(String hash);

        boolean existsBySlotIdAndEmailAndStatus(UUID slotId, String email, OfferBooking.Status status);

        boolean existsBySlotId(UUID slotId);

        List<OfferBooking> findByOfferIdOrderByCreatedAtDesc(UUID offerId);

        List<OfferBooking> findBySlotIdAndStatus(UUID slotId, OfferBooking.Status status);

        Optional<OfferBooking> findByIdAndOfferId(UUID id, UUID offerId);

        Optional<OfferBooking> findFirstBySlotIdAndEmailAndStatus(UUID slotId, String email, OfferBooking.Status status);

        List<OfferBooking> findByUserId(UUID userId);
    }

    public interface BookingPaymentRepository extends JpaRepository<BookingPayment, UUID> {
        Optional<BookingPayment> findByIdempotencyKey(String key);

        Optional<BookingPayment> findByProviderAndProviderRef(String provider, String providerRef);

        Optional<BookingPayment> findByIdAndBookingId(UUID id, UUID bookingId);

        boolean existsByBookingIdAndStatus(UUID bookingId, BookingPayment.Status status);

        List<BookingPayment> findByBookingIdAndStatus(UUID bookingId, BookingPayment.Status status);
    }

    public interface CoachConversationRepository extends JpaRepository<CoachConversation, UUID> {
        Optional<CoachConversation> findByUserId(UUID userId);

        List<CoachConversation> findAllByOrderByLastMessageAtDesc();

        long countByLastAuthor(CoachConversation.Side author);
    }

    public interface CoachMessageRepository extends JpaRepository<CoachMessage, UUID> {
        List<CoachMessage> findTop300ByConversationIdOrderByCreatedAtDescIdDesc(UUID conversationId);

        boolean existsByAuthorUserIdAndClientKey(UUID authorUserId, String clientKey);
    }

    public interface ClientProfileRepository extends JpaRepository<ClientProfile, UUID> {
        Optional<ClientProfile> findByUserId(UUID userId);

        List<ClientProfile> findByUserIdIn(Collection<UUID> userIds);
    }

    public interface CoachReviewRepository extends JpaRepository<CoachReview, UUID> {
        boolean existsByBookingId(UUID bookingId);
    }

    public interface ClientFavoriteRepository extends JpaRepository<ClientFavorite, UUID> {
        Optional<ClientFavorite> findByUserIdAndCoachProfileId(UUID userId, UUID coachProfileId);
    }
}
