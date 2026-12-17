package sn.jappo.coach.read;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectures des avis sur les coachs (étape 47), hors filtre de structure : ils s'affichent sur les
 * pages publiques. Les avis masqués par la plateforme ne sortent jamais d'ici.
 */
@Component
public class ReviewReads {

    private final JdbcTemplate jdbc;

    public ReviewReads(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Note moyenne (une décimale) et nombre d'avis visibles. */
    public record Rating(double average, int count) {
        public static final Rating NONE = new Rating(0, 0);
    }

    /** Un avis tel qu'on le montre : prénom et initiale de l'auteur, jamais son adresse. */
    public record PublicReview(UUID id, String firstName, String lastInitial, int rating, String comment, Instant at,
                               String offerTitle) {
    }

    /** Une réservation, vue pour savoir si la personne peut laisser un avis. */
    public record Reviewable(UUID bookingId, UUID organizationId, String status, boolean slotCancelled, Instant endsAt,
                             boolean reviewed, String offerTitle) {
    }

    private static final String VISIBLE = "r.hidden_at IS NULL";

    /** La note de chaque espace de coach qui a au moins un avis visible (clé : structure). */
    public Map<UUID, Rating> ratings() {
        Map<UUID, Rating> byOrg = new HashMap<>();
        jdbc.query("SELECT BIN_TO_UUID(r.organization_id) AS org_id, AVG(r.rating) AS avg_rating, COUNT(*) AS n "
                        + "FROM coach_review r WHERE " + VISIBLE + " GROUP BY r.organization_id",
                rs -> { byOrg.put(UUID.fromString(rs.getString("org_id")), rating(rs.getDouble("avg_rating"), rs.getInt("n"))); });
        return byOrg;
    }

    public Rating rating(UUID organizationId) {
        return jdbc.query("SELECT AVG(r.rating) AS avg_rating, COUNT(*) AS n FROM coach_review r WHERE "
                        + VISIBLE + " AND r.organization_id = UUID_TO_BIN(?)",
                (rs, i) -> rating(rs.getDouble("avg_rating"), rs.getInt("n")), organizationId.toString())
                .stream().findFirst().orElse(Rating.NONE);
    }

    /** Les avis visibles d'un coach, les plus récents d'abord. */
    public List<PublicReview> forCoach(UUID organizationId, int limit) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(r.id) AS id, r.rating, r.comment, r.created_at, u.first_name, u.last_name, f.title
                FROM coach_review r
                  JOIN user_account u ON u.id = r.author_user_id
                  JOIN offer_booking b ON b.id = r.booking_id
                  JOIN coach_offer f ON f.id = b.offer_id
                WHERE r.hidden_at IS NULL AND r.organization_id = UUID_TO_BIN(?)
                ORDER BY r.created_at DESC LIMIT ?
                """, (rs, i) -> new PublicReview(UUID.fromString(rs.getString("id")), rs.getString("first_name"),
                initial(rs.getString("last_name")), rs.getInt("rating"), rs.getString("comment"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("title")), organizationId.toString(), limit);
    }

    /** Une de mes réservations (voir {@link CoachReads#MINE}). */
    public Optional<Reviewable> reviewable(UUID bookingId, UUID userId, String email) {
        Object[] mine = CoachReads.mine(userId, email);
        return jdbc.query("""
                SELECT BIN_TO_UUID(b.id) AS id, BIN_TO_UUID(b.organization_id) AS org_id, b.status,
                  s.cancelled_at IS NOT NULL AS slot_cancelled, s.ends_at, f.title,
                  EXISTS (SELECT 1 FROM coach_review r WHERE r.booking_id = b.id) AS reviewed
                FROM offer_booking b JOIN offer_slot s ON s.id = b.slot_id JOIN coach_offer f ON f.id = b.offer_id
                WHERE b.id = UUID_TO_BIN(?) AND """ + CoachReads.MINE, (rs, i) -> new Reviewable(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                rs.getString("status"), rs.getBoolean("slot_cancelled"), rs.getTimestamp("ends_at").toInstant(),
                rs.getBoolean("reviewed"), rs.getString("title")), bookingId.toString(), mine[0], mine[1], mine[2]).stream().findFirst();
    }

    /** La note laissée sur chacune de ces réservations (clé : réservation). */
    public Map<UUID, Integer> myRatings(List<UUID> bookingIds) {
        Map<UUID, Integer> byBooking = new HashMap<>();
        if (bookingIds.isEmpty()) return byBooking;
        String marks = String.join(",", bookingIds.stream().map(id -> "UUID_TO_BIN(?)").toList());
        jdbc.query("SELECT BIN_TO_UUID(r.booking_id) AS id, r.rating FROM coach_review r WHERE r.booking_id IN (" + marks + ")",
                rs -> { byBooking.put(UUID.fromString(rs.getString("id")), rs.getInt("rating")); },
                bookingIds.stream().map(UUID::toString).toArray());
        return byBooking;
    }

    private static Rating rating(double average, int count) {
        return count == 0 ? Rating.NONE : new Rating(Math.round(average * 10) / 10.0, count);
    }

    private static String initial(String lastName) {
        return lastName == null || lastName.isBlank() ? "" : lastName.strip().substring(0, 1).toUpperCase() + ".";
    }

    /** Un avis vu depuis la console de la plateforme (masqués compris). */
    public record ConsoleReview(UUID id, UUID organizationId, String coachName, String coachSlug, String author,
                                int rating, String comment, Instant createdAt, Instant hiddenAt) {
    }

    /** Console : les 300 avis les plus récents, masqués en premier ; q cherche dans le commentaire, le coach (nom, adresse), l'auteur. */
    public List<ConsoleReview> console(String q) {
        String like = q == null || q.isBlank() ? null
                : "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.query("""
                SELECT BIN_TO_UUID(r.id) AS id, BIN_TO_UUID(r.organization_id) AS org_id, o.name AS coach_name, p.slug AS coach_slug,
                  CONCAT(u.first_name, ' ', LEFT(u.last_name, 1), '.') AS author, r.rating, r.comment, r.created_at, r.hidden_at
                FROM coach_review r JOIN organization o ON o.id = r.organization_id
                  JOIN user_account u ON u.id = r.author_user_id
                  LEFT JOIN coach_profile p ON p.organization_id = r.organization_id
                WHERE (? IS NULL OR r.comment LIKE ? OR o.name LIKE ? OR p.slug LIKE ? OR u.first_name LIKE ? OR u.last_name LIKE ?)
                ORDER BY r.hidden_at IS NULL, r.created_at DESC LIMIT 300
                """, (rs, i) -> {
            java.sql.Timestamp hidden = rs.getTimestamp("hidden_at");
            return new ConsoleReview(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                    rs.getString("coach_name"), rs.getString("coach_slug"), rs.getString("author"), rs.getInt("rating"),
                    rs.getString("comment"), rs.getTimestamp("created_at").toInstant(), hidden == null ? null : hidden.toInstant());
        }, like, like, like, like, like, like);
    }
}
