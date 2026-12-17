package sn.jappo.coach.read;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectures et écritures de service sur les paiements, toutes structures confondues (étape 52) :
 * trouver l'espace d'un paiement, les places dont le délai de paiement est passé, les paiements
 * simulés à régler, et suivre un changement d'adresse sur les réservations d'un compte.
 */
@Component
public class PaymentReads {

    /** Un paiement et l'espace du coach auquel il appartient. */
    public record PaymentRef(UUID id, UUID organizationId, UUID bookingId, String providerRef, String phone) {
    }

    /** Une réservation et l'espace du coach. */
    public record HeldBooking(UUID id, UUID organizationId) {
    }

    private final JdbcTemplate jdbc;

    public PaymentReads(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String PAYMENT = """
            SELECT BIN_TO_UUID(p.id) AS id, BIN_TO_UUID(p.organization_id) AS org_id, BIN_TO_UUID(p.booking_id) AS booking_id,
              p.provider_ref, p.phone
            FROM booking_payment p
            """;

    private static PaymentRef payment(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PaymentRef(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                UUID.fromString(rs.getString("booking_id")), rs.getString("provider_ref"), rs.getString("phone"));
    }

    /** Un paiement d'une de mes réservations (voir {@link CoachReads#MINE}). */
    public Optional<PaymentRef> myPayment(UUID paymentId, UUID userId, String email) {
        Object[] mine = CoachReads.mine(userId, email);
        return jdbc.query(PAYMENT + " JOIN offer_booking b ON b.id = p.booking_id WHERE p.id = UUID_TO_BIN(?) AND " + CoachReads.MINE,
                (rs, i) -> payment(rs), paymentId.toString(), mine[0], mine[1], mine[2]).stream().findFirst();
    }

    /** Un paiement d'après la référence du prestataire (sa confirmation). */
    public Optional<PaymentRef> byProviderRef(String provider, String providerRef) {
        return jdbc.query(PAYMENT + " WHERE p.provider = ? AND p.provider_ref = ?", (rs, i) -> payment(rs), provider, providerRef)
                .stream().findFirst();
    }

    /** Paiements encore en attente chez ce prestataire, créés avant {@code before}. */
    public List<PaymentRef> pending(String provider, Instant before) {
        return jdbc.query(PAYMENT + " WHERE p.status = 'PENDING' AND p.provider = ? AND p.created_at <= ? ORDER BY p.created_at LIMIT 200",
                (rs, i) -> payment(rs), provider, Timestamp.from(before));
    }

    /**
     * Places gardées dont le délai est passé, sans paiement en cours de validation. Un paiement resté
     * sans réponse plus de 30 minutes ne bloque plus la place.
     */
    public List<HeldBooking> expiredHolds(Instant now) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(b.id) AS id, BIN_TO_UUID(b.organization_id) AS org_id FROM offer_booking b
                WHERE b.status = 'PENDING_PAYMENT' AND b.hold_until < ?
                  AND NOT EXISTS (SELECT 1 FROM booking_payment p WHERE p.booking_id = b.id AND p.status = 'PENDING'
                                    AND p.created_at > ?)
                ORDER BY b.hold_until LIMIT 500
                """, (rs, i) -> new HeldBooking(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id"))),
                Timestamp.from(now), Timestamp.from(now.minus(java.time.Duration.ofMinutes(30))));
    }

    /** Les réservations confirmées et à venir d'un compte, tous espaces confondus. */
    public List<HeldBooking> upcomingConfirmed(UUID userId, Instant now) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(b.id) AS id, BIN_TO_UUID(b.organization_id) AS org_id FROM offer_booking b
                JOIN offer_slot s ON s.id = b.slot_id
                WHERE b.user_id = UUID_TO_BIN(?) AND b.status = 'CONFIRMED' AND s.starts_at > ? AND s.cancelled_at IS NULL
                ORDER BY s.starts_at LIMIT 50
                """, (rs, i) -> new HeldBooking(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id"))),
                userId.toString(), Timestamp.from(now));
    }

    /** L'adresse d'un compte a changé : ses réservations suivent (elles se retrouvent par l'adresse). */
    public int moveBookings(UUID userId, String oldEmail, String newEmail) {
        return jdbc.update("""
                UPDATE offer_booking SET email = ? WHERE email = ? AND user_id = UUID_TO_BIN(?)
                """, newEmail, oldEmail, userId.toString());
    }
}
