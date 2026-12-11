package sn.jappo.helpdesk.read;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectures du support, hors filtre de structure : une demande n'appartient à aucune structure.
 * Les noms viennent des comptes pour rester à jour.
 */
@Component
public class HelpdeskReads {

    private static final int LIMIT = 200;

    private final JdbcTemplate jdbc;

    public HelpdeskReads(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Person(UUID id, String firstName, String lastName, String email, String locale) {
        public String fullName() {
            return (firstName + " " + lastName).trim();
        }
    }

    public record RequestRow(UUID id, String subject, String category, String status, Instant createdAt, Instant lastActivityAt,
                             UUID requesterId, String requesterName, String requesterEmail, boolean guest,
                             UUID organizationId, String organizationName, UUID assigneeId, String assigneeName,
                             String pageUrl, String userAgent, long messages, boolean lastFromStaff) {
    }

    public record MessageRow(UUID id, Instant at, UUID authorId, String authorName, boolean fromStaff, boolean internal, String body) {
    }

    public Optional<Person> person(UUID userId) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(id) AS id, first_name, last_name, email, locale FROM user_account WHERE id = UUID_TO_BIN(?)
                """, (rs, i) -> person(rs), userId.toString()).stream().findFirst();
    }

    /** L'équipe de la plateforme à prévenir d'une nouvelle demande (comptes non bloqués). */
    public List<Person> staff() {
        return jdbc.query("""
                SELECT BIN_TO_UUID(id) AS id, first_name, last_name, email, locale FROM user_account
                WHERE platform_role IN ('SUPPORT', 'SUPER_ADMIN') AND disabled_at IS NULL
                """, (rs, i) -> person(rs));
    }

    private static final String REQUEST_SELECT = """
            SELECT BIN_TO_UUID(r.id) AS id, r.subject, r.category, r.status, r.created_at, r.last_activity_at,
              BIN_TO_UUID(r.requester_id) AS requester_id, r.requester_name, r.requester_email,
              BIN_TO_UUID(r.organization_id) AS organization_id, o.name AS organization_name,
              BIN_TO_UUID(r.assignee_id) AS assignee_id, CONCAT(a.first_name, ' ', a.last_name) AS assignee_name,
              r.page_url, r.user_agent,
              (SELECT COUNT(*) FROM support_message m WHERE m.request_id = r.id AND m.internal = FALSE) AS messages,
              COALESCE((SELECT m.from_staff FROM support_message m WHERE m.request_id = r.id AND m.internal = FALSE
                        ORDER BY m.created_at DESC, m.id DESC LIMIT 1), FALSE) AS last_from_staff
            FROM support_request r
            LEFT JOIN organization o ON o.id = r.organization_id
            LEFT JOIN user_account a ON a.id = r.assignee_id
            """;

    public List<RequestRow> mine(UUID userId) {
        return jdbc.query(REQUEST_SELECT + """
                WHERE r.requester_id = UUID_TO_BIN(?)
                ORDER BY r.last_activity_at DESC, r.id DESC LIMIT ?
                """, (rs, i) -> request(rs), userId.toString(), LIMIT);
    }

    /**
     * File de l'équipe. {@code status} null : toutes les demandes non réglées ; {@code assignee}
     * non null : seulement celles de cette personne.
     */
    public List<RequestRow> queue(String status, UUID assignee, String query) {
        String like = like(query);
        return jdbc.query(REQUEST_SELECT + """
                WHERE (? IS NULL AND r.status <> 'RESOLVED' OR r.status = ?)
                  AND (? IS NULL OR r.assignee_id = UUID_TO_BIN(?))
                  AND (? IS NULL OR r.subject LIKE ? OR r.requester_email LIKE ? OR r.requester_name LIKE ?)
                ORDER BY FIELD(r.status, 'OPEN', 'IN_PROGRESS', 'WAITING', 'RESOLVED'), r.last_activity_at DESC, r.id DESC
                LIMIT ?
                """, (rs, i) -> request(rs), status, status, str(assignee), str(assignee), like, like, like, like, LIMIT);
    }

    public Optional<RequestRow> request(UUID id) {
        return jdbc.query(REQUEST_SELECT + " WHERE r.id = UUID_TO_BIN(?)", (rs, i) -> request(rs), id.toString())
                .stream().findFirst();
    }

    public long openCount() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM support_request WHERE status = 'OPEN'", Long.class);
        return count == null ? 0 : count;
    }

    public List<MessageRow> messages(UUID requestId, boolean withInternal) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(m.id) AS id, m.created_at, BIN_TO_UUID(m.author_id) AS author_id,
                  COALESCE(CONCAT(u.first_name, ' ', u.last_name), r.requester_name) AS author_name,
                  m.from_staff, m.internal, m.body
                FROM support_message m
                JOIN support_request r ON r.id = m.request_id
                LEFT JOIN user_account u ON u.id = m.author_id
                WHERE m.request_id = UUID_TO_BIN(?) AND (? OR m.internal = FALSE)
                ORDER BY m.created_at, m.id
                """, (rs, i) -> new MessageRow(uuid(rs, "id"), instant(rs, "created_at"), uuid(rs, "author_id"),
                        rs.getString("author_name"), rs.getBoolean("from_staff"), rs.getBoolean("internal"), rs.getString("body")),
                requestId.toString(), withInternal);
    }

    private static Person person(ResultSet rs) throws SQLException {
        return new Person(uuid(rs, "id"), rs.getString("first_name"), rs.getString("last_name"), rs.getString("email"),
                rs.getString("locale"));
    }

    private static RequestRow request(ResultSet rs) throws SQLException {
        UUID requester = uuid(rs, "requester_id");
        return new RequestRow(uuid(rs, "id"), rs.getString("subject"), rs.getString("category"), rs.getString("status"),
                instant(rs, "created_at"), instant(rs, "last_activity_at"), requester, rs.getString("requester_name"),
                rs.getString("requester_email"), requester == null, uuid(rs, "organization_id"), rs.getString("organization_name"),
                uuid(rs, "assignee_id"), rs.getString("assignee_name"), rs.getString("page_url"), rs.getString("user_agent"),
                rs.getLong("messages"), rs.getBoolean("last_from_staff"));
    }

    private static String like(String query) {
        if (query == null || query.isBlank()) return null;
        return "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static String str(UUID id) {
        return id == null ? null : id.toString();
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : UUID.fromString(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
