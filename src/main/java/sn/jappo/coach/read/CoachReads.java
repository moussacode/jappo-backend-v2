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
                              String linkedinUrl, UUID photoFileId, UUID coverFileId) {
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
                              String coachFirstName, String coachLastName, String activityName, boolean coachHasPhoto,
                              UUID coverFileId) {
    }

    public record PublicSlot(UUID id, Instant startsAt, Instant endsAt, int capacity, int seatsTaken) {
    }

    private static final String OFFER_SELECT = """
            SELECT BIN_TO_UUID(f.organization_id) AS org_id, f.slug, f.kind, f.title, f.summary, f.description,
              f.online, f.location, f.duration_minutes, f.price_amount, f.currency, f.capacity,
              BIN_TO_UUID(f.cover_file_id) AS cover_id,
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
                rs.getString("activity_name"), rs.getBoolean("has_photo"), uuid(rs.getString("cover_id")));
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static final String COACH_SELECT = """
            SELECT BIN_TO_UUID(p.organization_id) AS org_id, p.slug, p.headline, p.bio, p.city, p.country_code,
              p.specialities, p.languages, p.online, p.onsite, p.whatsapp, p.linkedin_url,
              BIN_TO_UUID(p.cover_file_id) AS cover_id,
              o.name AS activity_name, BIN_TO_UUID(o.logo_file_id) AS photo_id,
              (SELECT u.first_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                 ORDER BY m.joined_at LIMIT 1) AS first_name,
              (SELECT u.last_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                 ORDER BY m.joined_at LIMIT 1) AS last_name
            """;
    private static final String COACH_FROM = """
            FROM coach_profile p JOIN organization o ON o.id = p.organization_id
            WHERE p.published_at IS NOT NULL AND p.hidden_at IS NULL
              AND o.suspended_at IS NULL AND o.org_type = 'COACH'
            """;

    public Optional<PublicCoach> published(String slug) {
        return jdbc.query(COACH_SELECT + COACH_FROM + " AND p.slug = ?", (rs, i) -> coach(rs), slug).stream().findFirst();
    }

    private static PublicCoach coach(ResultSet rs) throws SQLException {
        String photo = rs.getString("photo_id");
        return new PublicCoach(UUID.fromString(rs.getString("org_id")), rs.getString("slug"),
                rs.getString("first_name"), rs.getString("last_name"), rs.getString("activity_name"),
                rs.getString("headline"), rs.getString("bio"), rs.getString("city"), rs.getString("country_code"),
                CoachProfile.split(rs.getString("specialities")), CoachProfile.split(rs.getString("languages")),
                rs.getBoolean("online"), rs.getBoolean("onsite"), rs.getString("whatsapp"), rs.getString("linkedin_url"),
                photo == null ? null : UUID.fromString(photo), uuid(rs.getString("cover_id")));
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

    // ------------------------------------------------------------------ annuaire (étape 45)

    /** Un coach de l'annuaire et le résumé de ses offres publiées. */
    public record DirectoryCoach(PublicCoach coach, int offers, Integer fromPrice, String fromCurrency, boolean hasFree,
                                 boolean freeIntro, Instant nextAt, Instant publishedAt) {
    }

    /** Tous les profils publiés et visibles, les plus récents d'abord (au plus 500). */
    public List<DirectoryCoach> directory(Instant now) {
        return jdbc.query(COACH_SELECT + """
                  , p.published_at,
                  (SELECT COUNT(*) FROM coach_offer f WHERE f.organization_id = o.id AND f.status = 'PUBLISHED' AND f.hidden_at IS NULL) AS offers,
                  (SELECT f.price_amount FROM coach_offer f WHERE f.organization_id = o.id AND f.status = 'PUBLISHED'
                     AND f.hidden_at IS NULL AND f.price_amount IS NOT NULL ORDER BY f.price_amount LIMIT 1) AS from_price,
                  (SELECT f.currency FROM coach_offer f WHERE f.organization_id = o.id AND f.status = 'PUBLISHED'
                     AND f.hidden_at IS NULL AND f.price_amount IS NOT NULL ORDER BY f.price_amount LIMIT 1) AS from_currency,
                  EXISTS (SELECT 1 FROM coach_offer f WHERE f.organization_id = o.id AND f.status = 'PUBLISHED'
                     AND f.hidden_at IS NULL AND f.price_amount IS NULL) AS has_free,
                  EXISTS (SELECT 1 FROM coach_offer f WHERE f.organization_id = o.id AND f.status = 'PUBLISHED'
                     AND f.hidden_at IS NULL AND f.price_amount IS NULL AND f.kind = 'ONE_TO_ONE') AS free_intro,
                  (SELECT MIN(s.starts_at) FROM offer_slot s JOIN coach_offer f ON f.id = s.offer_id
                     WHERE f.organization_id = o.id AND f.status = 'PUBLISHED' AND f.hidden_at IS NULL
                       AND s.cancelled_at IS NULL AND s.starts_at > ? AND s.seats_taken < s.capacity) AS next_at
                """ + COACH_FROM + " ORDER BY p.published_at DESC LIMIT 500", (rs, i) -> {
            int price = rs.getInt("from_price");
            Integer from = rs.wasNull() ? null : price;
            Timestamp next = rs.getTimestamp("next_at");
            return new DirectoryCoach(coach(rs), rs.getInt("offers"), from, rs.getString("from_currency"),
                    rs.getBoolean("has_free"), rs.getBoolean("free_intro"), next == null ? null : next.toInstant(),
                    rs.getTimestamp("published_at").toInstant());
        }, Timestamp.from(now));
    }

    /** Toutes les offres publiées et visibles, les plus récentes d'abord (au plus 500). */
    public List<PublicOffer> allPublishedOffers() {
        return jdbc.query(OFFER_SELECT + " ORDER BY f.published_at DESC LIMIT 500", (rs, i) -> offer(rs));
    }

    /** Prochaine date avec de la place, pour chaque offre publiée (clé : adresse de l'offre). */
    public Map<String, Instant> allNextSlots(Instant now) {
        Map<String, Instant> next = new HashMap<>();
        jdbc.query("""
                SELECT f.slug, MIN(s.starts_at) AS next_at FROM offer_slot s JOIN coach_offer f ON f.id = s.offer_id
                WHERE f.status = 'PUBLISHED' AND f.hidden_at IS NULL AND s.cancelled_at IS NULL AND s.starts_at > ?
                  AND s.seats_taken < s.capacity
                GROUP BY f.slug
                """, rs -> { next.put(rs.getString("slug"), rs.getTimestamp("next_at").toInstant()); }, Timestamp.from(now));
        return next;
    }

    /** Spécialités et langues de chaque coach publié (clé : structure), pour filtrer les offres. */
    public Map<UUID, PublicCoach> publishedCoachesByOrganization(Instant now) {
        Map<UUID, PublicCoach> byOrg = new HashMap<>();
        for (DirectoryCoach d : directory(now)) byOrg.put(d.coach().organizationId(), d.coach());
        return byOrg;
    }

    // ------------------------------------------------------------------ preuves, à la une, agenda (étape 51)

    /**
     * Ce qu'un coach a déjà fait sur JAPPO : dates passées avec au moins une réservation confirmée,
     * personnes différentes accueillies (par email), et depuis quand sa page est publiée.
     */
    public record CoachProof(int sessions, int people, Instant since) {
    }

    public CoachProof proof(UUID organizationId, Instant now) {
        return jdbc.queryForObject("""
                SELECT
                  (SELECT COUNT(DISTINCT s.id) FROM offer_slot s JOIN offer_booking b ON b.slot_id = s.id AND b.status = 'CONFIRMED'
                     WHERE s.organization_id = p.organization_id AND s.cancelled_at IS NULL AND s.ends_at < ?) AS sessions,
                  (SELECT COUNT(DISTINCT b.email) FROM offer_booking b JOIN offer_slot s ON s.id = b.slot_id
                     WHERE b.organization_id = p.organization_id AND b.status = 'CONFIRMED' AND s.cancelled_at IS NULL
                       AND s.ends_at < ?) AS people,
                  p.published_at
                FROM coach_profile p WHERE p.organization_id = UUID_TO_BIN(?)
                """, (rs, i) -> {
            Timestamp since = rs.getTimestamp("published_at");
            return new CoachProof(rs.getInt("sessions"), rs.getInt("people"), since == null ? null : since.toInstant());
        }, Timestamp.from(now), Timestamp.from(now), organizationId.toString());
    }

    /** Adresses des coachs à la une en ce moment, le plus récemment choisi d'abord. */
    public List<String> featuredSlugs(Instant now) {
        return jdbc.query("SELECT p.slug " + COACH_FROM + """
                  AND p.featured_until > ? AND p.featured_from <= ?
                ORDER BY p.featured_from DESC LIMIT 10
                """, (rs, i) -> rs.getString("slug"), Timestamp.from(now), Timestamp.from(now));
    }

    /** Une date à venir d'un atelier ou d'un programme publié, pour l'agenda de l'annuaire. */
    public record AgendaSlot(UUID id, String offerSlug, Instant startsAt, Instant endsAt, int capacity, int seatsTaken) {
    }

    public List<AgendaSlot> agendaSlots(Instant now) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(s.id) AS id, f.slug, s.starts_at, s.ends_at, s.capacity, s.seats_taken
                FROM offer_slot s JOIN coach_offer f ON f.id = s.offer_id
                WHERE f.status = 'PUBLISHED' AND f.hidden_at IS NULL AND f.kind IN ('WORKSHOP', 'PROGRAM')
                  AND s.cancelled_at IS NULL AND s.starts_at > ?
                ORDER BY s.starts_at LIMIT 500
                """, (rs, i) -> new AgendaSlot(UUID.fromString(rs.getString("id")), rs.getString("slug"),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                rs.getInt("capacity"), rs.getInt("seats_taken")), Timestamp.from(now));
    }

    // ------------------------------------------------------------------ console de la plateforme

    /** Profils et offres vus par l'équipe de la plateforme, masqués compris. */
    public record ConsoleProfile(UUID id, UUID organizationId, String slug, String name, String headline, String email,
                                 Instant publishedAt, Instant hiddenAt, int offers, Instant featuredUntil) {
    }

    public record ConsoleOffer(UUID id, UUID organizationId, String slug, String title, String kind, String status,
                               String coachName, String coachSlug, Instant publishedAt, Instant hiddenAt, int bookings) {
    }

    public List<ConsoleProfile> consoleProfiles(String q) {
        String like = like(q);
        return jdbc.query("""
                SELECT BIN_TO_UUID(p.id) AS id, BIN_TO_UUID(p.organization_id) AS org_id, p.slug, p.headline,
                  p.published_at, p.hidden_at, p.featured_until, u.email, CONCAT(u.first_name, ' ', u.last_name) AS name,
                  (SELECT COUNT(*) FROM coach_offer f WHERE f.organization_id = p.organization_id AND f.status = 'PUBLISHED') AS offers
                FROM coach_profile p
                  LEFT JOIN member m ON m.id = (SELECT m2.id FROM member m2 WHERE m2.organization_id = p.organization_id
                    AND m2.role = 'ADMIN' AND m2.removed_at IS NULL ORDER BY m2.joined_at LIMIT 1)
                  LEFT JOIN user_account u ON u.id = m.user_id
                WHERE p.published_at IS NOT NULL
                  AND (? IS NULL OR p.slug LIKE ? OR p.headline LIKE ? OR u.email LIKE ? OR CONCAT(u.first_name, ' ', u.last_name) LIKE ?)
                ORDER BY p.hidden_at IS NULL, p.published_at DESC LIMIT 300
                """, (rs, i) -> {
            Timestamp hidden = rs.getTimestamp("hidden_at");
            Timestamp featured = rs.getTimestamp("featured_until");
            return new ConsoleProfile(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                    rs.getString("slug"), rs.getString("name"), rs.getString("headline"), rs.getString("email"),
                    rs.getTimestamp("published_at").toInstant(), hidden == null ? null : hidden.toInstant(), rs.getInt("offers"),
                    featured == null ? null : featured.toInstant());
        }, like, like, like, like, like);
    }

    public List<ConsoleOffer> consoleOffers(String q) {
        String like = like(q);
        return jdbc.query("""
                SELECT BIN_TO_UUID(f.id) AS id, BIN_TO_UUID(f.organization_id) AS org_id, f.slug, f.title, f.kind, f.status,
                  f.published_at, f.hidden_at, p.slug AS coach_slug, o.name AS coach_name,
                  (SELECT COUNT(*) FROM offer_booking b WHERE b.offer_id = f.id AND b.status = 'CONFIRMED') AS bookings
                FROM coach_offer f JOIN organization o ON o.id = f.organization_id
                  LEFT JOIN coach_profile p ON p.organization_id = f.organization_id
                WHERE f.published_at IS NOT NULL
                  AND (? IS NULL OR f.title LIKE ? OR f.slug LIKE ? OR o.name LIKE ?)
                ORDER BY f.hidden_at IS NULL, f.published_at DESC LIMIT 300
                """, (rs, i) -> {
            Timestamp hidden = rs.getTimestamp("hidden_at");
            return new ConsoleOffer(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                    rs.getString("slug"), rs.getString("title"), rs.getString("kind"), rs.getString("status"),
                    rs.getString("coach_name"), rs.getString("coach_slug"), rs.getTimestamp("published_at").toInstant(),
                    hidden == null ? null : hidden.toInstant(), rs.getInt("bookings"));
        }, like, like, like, like);
    }

    /** La structure d'un profil ou d'une offre (console). */
    public Optional<UUID> profileOrganization(UUID profileId) {
        return jdbc.query("SELECT BIN_TO_UUID(organization_id) AS org_id FROM coach_profile WHERE id = UUID_TO_BIN(?)",
                (rs, i) -> UUID.fromString(rs.getString("org_id")), profileId.toString()).stream().findFirst();
    }

    public Optional<UUID> offerOrganization(UUID offerId) {
        return jdbc.query("SELECT BIN_TO_UUID(organization_id) AS org_id FROM coach_offer WHERE id = UUID_TO_BIN(?)",
                (rs, i) -> UUID.fromString(rs.getString("org_id")), offerId.toString()).stream().findFirst();
    }

    private static String like(String q) {
        if (q == null || q.isBlank()) return null;
        return "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    // ------------------------------------------------------------------ échanges avec un coach (étape 45b)

    /** Un échange vu par la personne : le coach en face, le dernier message, non lu ou pas. */
    public record ClientConversation(UUID id, UUID organizationId, String coachSlug, String coachFirstName,
                                     String coachLastName, String activityName, boolean coachHasPhoto, Instant lastMessageAt,
                                     String lastAuthor, String lastPreview, boolean unread, boolean blocked) {
    }

    private static final String CLIENT_CONVERSATION = """
            SELECT BIN_TO_UUID(c.id) AS id, BIN_TO_UUID(c.organization_id) AS org_id, p.slug AS coach_slug,
              o.name AS activity_name, o.logo_file_id IS NOT NULL AS has_photo, c.last_message_at, c.last_author,
              c.last_preview, c.blocked_at IS NOT NULL AS blocked,
              (c.last_author = 'COACH' AND c.client_read_at IS NULL) AS unread,
              (SELECT u.first_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL ORDER BY m.joined_at LIMIT 1) AS first_name,
              (SELECT u.last_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL ORDER BY m.joined_at LIMIT 1) AS last_name
            FROM coach_conversation c JOIN organization o ON o.id = c.organization_id
              LEFT JOIN coach_profile p ON p.organization_id = c.organization_id
            WHERE c.user_id = UUID_TO_BIN(?)
            """;

    public List<ClientConversation> clientConversations(UUID userId) {
        return jdbc.query(CLIENT_CONVERSATION + " ORDER BY c.last_message_at DESC LIMIT 200", (rs, i) -> clientConversation(rs),
                userId.toString());
    }

    public Optional<ClientConversation> clientConversation(UUID userId, UUID conversationId) {
        return jdbc.query(CLIENT_CONVERSATION + " AND c.id = UUID_TO_BIN(?)", (rs, i) -> clientConversation(rs),
                userId.toString(), conversationId.toString()).stream().findFirst();
    }

    private static ClientConversation clientConversation(ResultSet rs) throws SQLException {
        return new ClientConversation(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                rs.getString("coach_slug"), rs.getString("first_name"), rs.getString("last_name"), rs.getString("activity_name"),
                rs.getBoolean("has_photo"), rs.getTimestamp("last_message_at").toInstant(), rs.getString("last_author"),
                rs.getString("last_preview"), rs.getBoolean("unread"), rs.getBoolean("blocked"));
    }

    /** Une personne inscrite : nom, email, langue (échanges avec un coach). */
    public record Person(UUID id, String firstName, String lastName, String email, String locale) {
        public String fullName() {
            return ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).strip();
        }
    }

    public java.util.Map<UUID, Person> people(java.util.Collection<UUID> ids) {
        java.util.Map<UUID, Person> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        String marks = String.join(",", java.util.Collections.nCopies(ids.size(), "UUID_TO_BIN(?)"));
        jdbc.query("SELECT BIN_TO_UUID(id) AS id, first_name, last_name, email, locale FROM user_account WHERE id IN (" + marks + ")",
                rs -> {
                    UUID id = UUID.fromString(rs.getString("id"));
                    out.put(id, new Person(id, rs.getString("first_name"), rs.getString("last_name"), rs.getString("email"),
                            rs.getString("locale")));
                }, ids.stream().map(UUID::toString).toArray());
        return out;
    }

    /** L'adresse de l'espace (lien dans les emails). */
    public String organizationSlug(UUID organizationId) {
        return jdbc.query("SELECT slug FROM organization WHERE id = UUID_TO_BIN(?)", (rs, i) -> rs.getString("slug"),
                organizationId.toString()).stream().findFirst().orElse("");
    }

    /** La personne est-elle membre de cet espace (un coach ne s'écrit pas à lui-même) ? */
    public boolean isMember(UUID organizationId, UUID userId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM member WHERE organization_id = UUID_TO_BIN(?) AND user_id = UUID_TO_BIN(?) AND removed_at IS NULL
                """, Integer.class, organizationId.toString(), userId.toString());
        return n != null && n > 0;
    }

    // ------------------------------------------------------------------ espace de l'entrepreneur (étape 46)

    /** Une réservation vue par la personne inscrite, toutes structures confondues. */
    public record ClientBooking(UUID id, UUID organizationId, String status, String cancelledBy, String offerSlug,
                                String offerTitle, String offerKind, boolean online, String location, Instant startsAt,
                                Instant endsAt, boolean slotCancelled, String coachSlug, String coachFirstName,
                                String coachLastName, String activityName, boolean coachHasPhoto, Instant bookedAt,
                                UUID slotId, Integer amount, String currency, Instant holdUntil, Instant paidAt) {
    }

    /**
     * « À moi » (réservation {@code b}) : prise avec mon compte ; ou, sans compte, avec mon adresse, mais
     * seulement une fois l'adresse vérifiée. Sinon, créer un compte avec l'adresse d'un autre suffirait à
     * voir et annuler ses réservations. Paramètres : {@link #mine(UUID, String)}.
     */
    public static final String MINE = """
            (b.user_id = UUID_TO_BIN(?) OR (b.user_id IS NULL AND b.email = ? AND EXISTS (
              SELECT 1 FROM user_account va WHERE va.id = UUID_TO_BIN(?) AND va.email_verified_at IS NOT NULL)))""";

    public static Object[] mine(UUID userId, String email) {
        return new Object[]{userId.toString(), email, userId.toString()};
    }

    private static final String CLIENT_BOOKING = """
            SELECT BIN_TO_UUID(b.id) AS id, BIN_TO_UUID(b.organization_id) AS org_id, b.status, b.cancelled_by,
              f.slug AS offer_slug, f.title, f.kind, f.online, f.location, s.starts_at, s.ends_at,
              s.cancelled_at IS NOT NULL AS slot_cancelled, b.created_at,
              BIN_TO_UUID(b.slot_id) AS slot_id, b.amount, b.currency, b.hold_until, b.paid_at,
              CASE WHEN p.published_at IS NOT NULL AND p.hidden_at IS NULL THEN p.slug END AS coach_slug,
              o.name AS activity_name, o.logo_file_id IS NOT NULL AS has_photo,
              (SELECT u.first_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                 ORDER BY m.joined_at LIMIT 1) AS first_name,
              (SELECT u.last_name FROM member m JOIN user_account u ON u.id = m.user_id
                 WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL
                 ORDER BY m.joined_at LIMIT 1) AS last_name
            FROM offer_booking b
              JOIN offer_slot s ON s.id = b.slot_id
              JOIN coach_offer f ON f.id = b.offer_id
              JOIN organization o ON o.id = b.organization_id
              LEFT JOIN coach_profile p ON p.organization_id = b.organization_id
            WHERE """ + MINE + " AND b.status <> 'EXPIRED' ";


    /** Mes réservations, avec mon compte ou, adresse vérifiée, d'avant mon compte (300 au plus). */
    public List<ClientBooking> clientBookings(UUID userId, String email) {
        return jdbc.query(CLIENT_BOOKING + " ORDER BY s.starts_at DESC LIMIT 300", (rs, i) -> clientBooking(rs), mine(userId, email));
    }

    /** Une de mes réservations (voir {@link #MINE}). */
    public Optional<BookingRef> myBooking(UUID bookingId, UUID userId, String email) {
        Object[] mine = mine(userId, email);
        return jdbc.query("SELECT BIN_TO_UUID(b.id) AS id, BIN_TO_UUID(b.organization_id) AS org_id FROM offer_booking b "
                        + "WHERE b.id = UUID_TO_BIN(?) AND " + MINE,
                (rs, i) -> new BookingRef(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id"))),
                bookingId.toString(), mine[0], mine[1], mine[2]).stream().findFirst();
    }

    private static ClientBooking clientBooking(ResultSet rs) throws SQLException {
        return new ClientBooking(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("org_id")),
                rs.getString("status"), rs.getString("cancelled_by"), rs.getString("offer_slug"), rs.getString("title"),
                rs.getString("kind"), rs.getBoolean("online"), rs.getString("location"),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                rs.getBoolean("slot_cancelled"), rs.getString("coach_slug"), rs.getString("first_name"),
                rs.getString("last_name"), rs.getString("activity_name"), rs.getBoolean("has_photo"),
                rs.getTimestamp("created_at").toInstant(), UUID.fromString(rs.getString("slot_id")),
                (Integer) rs.getObject("amount"), rs.getString("currency"), instant(rs.getTimestamp("hold_until")),
                instant(rs.getTimestamp("paid_at")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    /** L'identifiant du profil d'un coach publié, d'après son adresse. */
    public Optional<UUID> publishedProfileId(String slug) {
        return jdbc.query("SELECT BIN_TO_UUID(p.id) AS id " + COACH_FROM + " AND p.slug = ?",
                (rs, i) -> UUID.fromString(rs.getString("id")), slug).stream().findFirst();
    }

    /** Les coachs favoris d'une personne encore visibles, les plus récents d'abord. */
    public List<String> favoriteSlugs(UUID userId) {
        return jdbc.query("SELECT p.slug " + COACH_FROM.replace("FROM coach_profile p",
                        "FROM client_favorite fav JOIN coach_profile p ON p.id = fav.coach_profile_id")
                        + " AND fav.user_id = UUID_TO_BIN(?) ORDER BY fav.created_at DESC",
                (rs, i) -> rs.getString("slug"), userId.toString());
    }
}
