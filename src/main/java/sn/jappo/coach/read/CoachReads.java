package sn.jappo.coach.read;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import sn.jappo.coach.domain.CoachProfile;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectures publiques des coachs, hors filtre de structure : la page /c/{slug} se lit sans compte.
 * Seuls les profils publiés, non masqués, d'un espace de coach actif sortent d'ici.
 */
@Component
public class CoachReads {

    private final JdbcTemplate jdbc;

    public CoachReads(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record PublicCoach(UUID organizationId, String slug, String firstName, String lastName, String activityName,
                              String headline, String bio, String city, String countryCode, List<String> specialities,
                              List<String> languages, boolean online, boolean onsite, String whatsapp,
                              String linkedinUrl, UUID photoFileId) {
    }

    /** L'adresse est-elle prise par un autre espace ? */
    public boolean slugTaken(String slug, UUID organizationId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM coach_profile WHERE slug = ? AND organization_id <> UUID_TO_BIN(?)
                """, Integer.class, slug, organizationId.toString());
        return n != null && n > 0;
    }

    public boolean offerSlugTaken(String slug) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM coach_offer WHERE slug = ?", Integer.class, slug);
        return n != null && n > 0;
    }

    public record PublicOffer(UUID organizationId, String slug, String kind, String title, String summary,
                              String description, boolean online, String location, int durationMinutes,
                              Integer priceAmount, String currency, int capacity, String coachSlug,
                              String coachFirstName, String coachLastName, String activityName, boolean coachHasPhoto) {
    }

    public record PublicSlot(UUID id, Instant startsAt, Instant endsAt, int capacity, int seatsTaken) {
    }

    private static final String OFFER_SELECT = """
            SELECT BIN_TO_UUID(f.organization_id) AS org_id, f.slug, f.kind, f.title, f.summary, f.description,
              f.online, f.location, f.duration_minutes, f.price_amount, f.currency, f.capacity,
              p.slug AS coach_slug, o.name AS activity_name, o.logo_file_id IS NOT NULL AS has_photo,
              (SELECT u.first_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                 ORDER BY m.joined_at LIMIT 1) AS first_name,
              (SELECT u.last_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                 ORDER BY m.joined_at LIMIT 1) AS last_name
            FROM coach_offer f JOIN organization o ON o.id = f.organization_id
              LEFT JOIN coach_profile p ON p.organization_id = o.id AND p.published_at IS NOT NULL AND p.hidden_at IS NULL
            WHERE f.status = 'PUBLISHED' AND f.hidden_at IS NULL AND o.suspended_at IS NULL AND o.org_type = 'COACH'
            """;

    /** Une offre publiée, avec son coach (le lien vers sa page seulement si elle est publiée). */
    public Optional<PublicOffer> publishedOffer(String slug) {
        return jdbc.query(OFFER_SELECT + " AND f.slug = ?", (rs, i) -> offer(rs), slug).stream().findFirst();
    }

    /** Les offres publiées d'un coach, pour sa page. */
    public List<PublicOffer> publishedOffers(UUID organizationId) {
        return jdbc.query(OFFER_SELECT + " AND f.organization_id = UUID_TO_BIN(?) ORDER BY f.published_at",
                (rs, i) -> offer(rs), organizationId.toString());
    }

    /** Créneaux à venir, non annulés, d'une offre publiée. */
    public List<PublicSlot> upcomingSlots(String offerSlug, Instant now) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(s.id) AS id, s.starts_at, s.ends_at, s.capacity, s.seats_taken
                FROM offer_slot s JOIN coach_offer f ON f.id = s.offer_id
                WHERE f.slug = ? AND s.cancelled_at IS NULL AND s.starts_at > ?
                ORDER BY s.starts_at LIMIT 100
                """, (rs, i) -> new PublicSlot(UUID.fromString(rs.getString("id")), rs.getTimestamp("starts_at").toInstant(),
                rs.getTimestamp("ends_at").toInstant(), rs.getInt("capacity"), rs.getInt("seats_taken")),
                offerSlug, Timestamp.from(now));
    }

    /** Prochaine date et créneaux à venir de chaque offre publiée d'un coach. */
    public Map<String, Instant> nextSlots(UUID organizationId, Instant now) {
        Map<String, Instant> next = new HashMap<>();
        jdbc.query("""
                SELECT f.slug, MIN(s.starts_at) AS next_at FROM offer_slot s JOIN coach_offer f ON f.id = s.offer_id
                WHERE f.organization_id = UUID_TO_BIN(?) AND s.cancelled_at IS NULL AND s.starts_at > ?
                  AND s.seats_taken < s.capacity
                GROUP BY f.slug
                """, rs -> { next.put(rs.getString("slug"), rs.getTimestamp("next_at").toInstant()); },
                organizationId.toString(), Timestamp.from(now));
        return next;
    }

    private static PublicOffer offer(ResultSet rs) throws SQLException {
        int price = rs.getInt("price_amount");
        Integer priceAmount = rs.wasNull() ? null : price;
        return new PublicOffer(UUID.fromString(rs.getString("org_id")), rs.getString("slug"), rs.getString("kind"),
                rs.getString("title"), rs.getString("summary"), rs.getString("description"), rs.getBoolean("online"),
                rs.getString("location"), rs.getInt("duration_minutes"), priceAmount, rs.getString("currency"),
                rs.getInt("capacity"), rs.getString("coach_slug"), rs.getString("first_name"), rs.getString("last_name"),
                rs.getString("activity_name"), rs.getBoolean("has_photo"));
    }

    public Optional<PublicCoach> published(String slug) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(p.organization_id) AS org_id, p.slug, p.headline, p.bio, p.city, p.country_code,
                  p.specialities, p.languages, p.online, p.onsite, p.whatsapp, p.linkedin_url,
                  o.name AS activity_name, BIN_TO_UUID(o.logo_file_id) AS photo_id,
                  (SELECT u.first_name FROM member m JOIN user_account u ON u.id = m.user_id
                     WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                     ORDER BY m.joined_at LIMIT 1) AS first_name,
                  (SELECT u.last_name FROM member m JOIN user_account u ON u.id = m.user_id
                     WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                     ORDER BY m.joined_at LIMIT 1) AS last_name
                FROM coach_profile p JOIN organization o ON o.id = p.organization_id
                WHERE p.slug = ? AND p.published_at IS NOT NULL AND p.hidden_at IS NULL
                  AND o.suspended_at IS NULL AND o.org_type = 'COACH'
                """, (rs, i) -> coach(rs), slug).stream().findFirst();
    }

    private static PublicCoach coach(ResultSet rs) throws SQLException {
        String photo = rs.getString("photo_id");
        return new PublicCoach(UUID.fromString(rs.getString("org_id")), rs.getString("slug"),
                rs.getString("first_name"), rs.getString("last_name"), rs.getString("activity_name"),
                rs.getString("headline"), rs.getString("bio"), rs.getString("city"), rs.getString("country_code"),
                CoachProfile.split(rs.getString("specialities")), CoachProfile.split(rs.getString("languages")),
                rs.getBoolean("online"), rs.getBoolean("onsite"), rs.getString("whatsapp"), rs.getString("linkedin_url"),
                photo == null ? null : UUID.fromString(photo));
    }

    /** Une réservation retrouvée par le secret de son lien d'annulation, et la structure qui la porte. */
    public record BookingRef(UUID id, UUID organizationId) {
    }

    public Optional<BookingRef> bookingByToken(String tokenHash) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(id) AS id, BIN_TO_UUID(organization_id) AS org_id FROM offer_booking
                WHERE cancel_token_hash = ?
                """, (rs, i) -> new BookingRef(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id"))),
                tokenHash).stream().findFirst();
    }

    /** À qui écrire dans un espace de coach : le premier admin, sa langue et le fuseau de l'espace. */
    public record CoachContact(String email, String firstName, String lastName, String locale, String timezone) {
    }

    public Optional<CoachContact> coachContact(UUID organizationId) {
        return jdbc.query("""
                SELECT u.email, u.first_name, u.last_name, u.locale, o.timezone
                FROM organization o JOIN member m ON m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                  JOIN user_account u ON u.id = m.user_id
                WHERE o.id = UUID_TO_BIN(?) ORDER BY m.joined_at LIMIT 1
                """, (rs, i) -> new CoachContact(rs.getString("email"), rs.getString("first_name"), rs.getString("last_name"), rs.getString("locale"),
                rs.getString("timezone")), organizationId.toString()).stream().findFirst();
    }
}
