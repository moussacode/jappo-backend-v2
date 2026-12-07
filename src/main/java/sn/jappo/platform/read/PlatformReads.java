package sn.jappo.platform.read;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectures de la console, à travers toutes les structures (SQL direct : le filtre de structure
 * d'Hibernate ne s'applique pas ici, c'est voulu). Uniquement des comptes, des structures et des
 * chiffres : jamais le contenu de l'accompagnement (docs/produit.md, décision D9).
 */
@Component
@Transactional(readOnly = true)
public class PlatformReads {

    private static final int LIST_LIMIT = 200;
    private static final int SEARCH_LIMIT = 50;

    private final JdbcTemplate jdbc;

    public PlatformReads(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Overview(long organizations, long suspendedOrganizations, long newOrganizations30d, long quietOrganizations,
                           long accounts, long activeAccounts7d, long activeAccounts30d, long newAccounts30d,
                           long meetingsThisMonth, long aiTokensThisMonth) {
    }

    public record OrganizationRow(UUID id, String name, String slug, Instant createdAt, Instant suspendedAt,
                                  String adminName, String adminEmail, long members, long programs, long projects,
                                  Instant lastActivityAt) {
    }

    public record OrganizationProfile(UUID id, String name, String slug, String type, String city, String countryCode,
                                      String email, String phone, String website, Instant createdAt, Instant suspendedAt,
                                      long programs, long cohorts, long projects, long meetings) {
    }

    public record MemberRow(UUID userId, String firstName, String lastName, String email, String role, Instant joinedAt,
                            Instant lastLoginAt, boolean blocked) {
    }

    public record AccountRow(UUID id, String firstName, String lastName, String email, boolean emailVerified, boolean google,
                             boolean blocked, String platformRole, Instant lastLoginAt, Instant createdAt, String locale) {
    }

    public record MembershipRow(UUID organizationId, String organizationName, String organizationSlug, String role,
                                Instant joinedAt, boolean organizationSuspended) {
    }

    public record AuditRow(UUID id, Instant at, UUID actorId, String actorName, String action, String targetType,
                           UUID targetId, String targetLabel, String detail) {
    }

    public Overview overview(Instant now, Instant monthStart, Instant nextMonthStart) {
        Timestamp d7 = ts(now.minusSeconds(7 * 86400L));
        Timestamp d30 = ts(now.minusSeconds(30 * 86400L));
        return jdbc.queryForObject("""
                SELECT
                  (SELECT COUNT(*) FROM organization) AS organizations,
                  (SELECT COUNT(*) FROM organization WHERE suspended_at IS NOT NULL) AS suspended,
                  (SELECT COUNT(*) FROM organization WHERE created_at >= ?) AS new_orgs,
                  (SELECT COUNT(*) FROM organization o WHERE o.suspended_at IS NULL AND NOT EXISTS (
                      SELECT 1 FROM member m JOIN user_account u ON u.id = m.user_id
                      WHERE m.organization_id = o.id AND m.removed_at IS NULL AND u.last_login_at >= ?)) AS quiet,
                  (SELECT COUNT(*) FROM user_account WHERE platform_role = 'USER') AS accounts,
                  (SELECT COUNT(*) FROM user_account WHERE platform_role = 'USER' AND last_login_at >= ?) AS active7,
                  (SELECT COUNT(*) FROM user_account WHERE platform_role = 'USER' AND last_login_at >= ?) AS active30,
                  (SELECT COUNT(*) FROM user_account WHERE platform_role = 'USER' AND created_at >= ?) AS new_accounts,
                  (SELECT COUNT(*) FROM meeting WHERE cancelled_at IS NULL AND starts_at >= ? AND starts_at < ?) AS meetings,
                  (SELECT COALESCE(SUM(input_tokens + output_tokens), 0) FROM ai_usage WHERE created_at >= ? AND created_at < ?) AS tokens
                """, (rs, i) -> new Overview(rs.getLong("organizations"), rs.getLong("suspended"), rs.getLong("new_orgs"),
                        rs.getLong("quiet"), rs.getLong("accounts"), rs.getLong("active7"), rs.getLong("active30"),
                        rs.getLong("new_accounts"), rs.getLong("meetings"), rs.getLong("tokens")),
                d30, d30, d7, d30, d30, ts(monthStart), ts(nextMonthStart), ts(monthStart), ts(nextMonthStart));
    }

    public List<OrganizationRow> organizations(String query) {
        String like = like(query);
        return jdbc.query("""
                SELECT BIN_TO_UUID(o.id) AS id, o.name, o.slug, o.created_at, o.suspended_at,
                  (SELECT CONCAT(u.first_name, ' ', u.last_name) FROM member m JOIN user_account u ON u.id = m.user_id
                     WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL ORDER BY m.joined_at LIMIT 1) AS admin_name,
                  (SELECT u.email FROM member m JOIN user_account u ON u.id = m.user_id
                     WHERE m.organization_id = o.id AND m.role = 'ADMIN' AND m.removed_at IS NULL ORDER BY m.joined_at LIMIT 1) AS admin_email,
                  (SELECT COUNT(*) FROM member m WHERE m.organization_id = o.id AND m.removed_at IS NULL) AS members,
                  (SELECT COUNT(*) FROM program p WHERE p.organization_id = o.id AND p.deleted_at IS NULL) AS programs,
                  (SELECT COUNT(*) FROM project p WHERE p.organization_id = o.id) AS projects,
                  (SELECT MAX(u.last_login_at) FROM member m JOIN user_account u ON u.id = m.user_id
                     WHERE m.organization_id = o.id AND m.removed_at IS NULL) AS last_activity
                FROM organization o
                WHERE ? IS NULL OR o.name LIKE ? OR o.slug LIKE ?
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT ?
                """, (rs, i) -> new OrganizationRow(uuid(rs, "id"), rs.getString("name"), rs.getString("slug"),
                        instant(rs, "created_at"), instant(rs, "suspended_at"), rs.getString("admin_name"), rs.getString("admin_email"),
                        rs.getLong("members"), rs.getLong("programs"), rs.getLong("projects"), instant(rs, "last_activity")),
                like, like, like, LIST_LIMIT);
    }

    public Optional<OrganizationProfile> organization(UUID id) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(o.id) AS id, o.name, o.slug, o.org_type, o.city, o.country_code, o.email, o.phone, o.website,
                  o.created_at, o.suspended_at,
                  (SELECT COUNT(*) FROM program p WHERE p.organization_id = o.id AND p.deleted_at IS NULL) AS programs,
                  (SELECT COUNT(*) FROM cohort c WHERE c.organization_id = o.id) AS cohorts,
                  (SELECT COUNT(*) FROM project p WHERE p.organization_id = o.id) AS projects,
                  (SELECT COUNT(*) FROM meeting mt WHERE mt.organization_id = o.id AND mt.cancelled_at IS NULL) AS meetings
                FROM organization o WHERE o.id = UUID_TO_BIN(?)
                """, (rs, i) -> new OrganizationProfile(uuid(rs, "id"), rs.getString("name"), rs.getString("slug"),
                        rs.getString("org_type"), rs.getString("city"), rs.getString("country_code"), rs.getString("email"),
                        rs.getString("phone"), rs.getString("website"), instant(rs, "created_at"), instant(rs, "suspended_at"),
                        rs.getLong("programs"), rs.getLong("cohorts"), rs.getLong("projects"), rs.getLong("meetings")),
                id.toString()).stream().findFirst();
    }

    public List<MemberRow> members(UUID organizationId) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(u.id) AS user_id, u.first_name, u.last_name, u.email, m.role, m.joined_at, u.last_login_at, u.disabled_at
                FROM member m JOIN user_account u ON u.id = m.user_id
                WHERE m.organization_id = UUID_TO_BIN(?) AND m.removed_at IS NULL
                ORDER BY FIELD(m.role, 'ADMIN', 'FACILITATOR', 'PARTICIPANT'), u.last_name, u.first_name
                """, (rs, i) -> new MemberRow(uuid(rs, "user_id"), rs.getString("first_name"), rs.getString("last_name"),
                        rs.getString("email"), rs.getString("role"), instant(rs, "joined_at"), instant(rs, "last_login_at"),
                        rs.getTimestamp("disabled_at") != null),
                organizationId.toString());
    }

    public List<AccountRow> accounts(String query) {
        String like = like(query);
        return jdbc.query(ACCOUNT_SELECT + """
                WHERE ? IS NULL OR u.email LIKE ? OR CONCAT(u.first_name, ' ', u.last_name) LIKE ?
                ORDER BY u.created_at DESC, u.id DESC
                LIMIT ?
                """, this::mapAccount, like, like, like, SEARCH_LIMIT);
    }

    public List<AccountRow> team() {
        return jdbc.query(ACCOUNT_SELECT + " WHERE u.platform_role <> 'USER' ORDER BY u.platform_role DESC, u.last_name", this::mapAccount);
    }

    public Optional<AccountRow> account(UUID id) {
        return jdbc.query(ACCOUNT_SELECT + " WHERE u.id = UUID_TO_BIN(?)", this::mapAccount, id.toString()).stream().findFirst();
    }

    public List<MembershipRow> memberships(UUID userId) {
        return jdbc.query("""
                SELECT BIN_TO_UUID(o.id) AS organization_id, o.name, o.slug, m.role, m.joined_at, o.suspended_at
                FROM member m JOIN organization o ON o.id = m.organization_id
                WHERE m.user_id = UUID_TO_BIN(?) AND m.removed_at IS NULL
                ORDER BY o.name
                """, (rs, i) -> new MembershipRow(uuid(rs, "organization_id"), rs.getString("name"), rs.getString("slug"),
                        rs.getString("role"), instant(rs, "joined_at"), rs.getTimestamp("suspended_at") != null),
                userId.toString());
    }

    /** Le journal, du plus récent au plus ancien ; seulement une cible si targetId est donné. */
    public List<AuditRow> audit(UUID targetId, int limit, int offset) {
        String target = targetId == null ? null : targetId.toString();
        return jdbc.query("""
                SELECT BIN_TO_UUID(a.id) AS id, a.created_at, BIN_TO_UUID(a.actor_id) AS actor_id,
                  CONCAT(u.first_name, ' ', u.last_name) AS actor_name, a.action, a.target_type,
                  BIN_TO_UUID(a.target_id) AS target_id, a.target_label, a.detail
                FROM platform_audit a JOIN user_account u ON u.id = a.actor_id
                WHERE ? IS NULL OR a.target_id = UUID_TO_BIN(?)
                ORDER BY a.created_at DESC, a.id DESC
                LIMIT ? OFFSET ?
                """, (rs, i) -> new AuditRow(uuid(rs, "id"), instant(rs, "created_at"), uuid(rs, "actor_id"),
                        rs.getString("actor_name"), rs.getString("action"), rs.getString("target_type"), uuid(rs, "target_id"),
                        rs.getString("target_label"), rs.getString("detail")),
                target, target, limit, offset);
    }

    private static final String ACCOUNT_SELECT = """
            SELECT BIN_TO_UUID(u.id) AS id, u.first_name, u.last_name, u.email, u.email_verified_at, u.google_subject,
              u.disabled_at, u.platform_role, u.last_login_at, u.created_at, u.locale
            FROM user_account u
            """;

    private AccountRow mapAccount(ResultSet rs, int i) throws SQLException {
        return new AccountRow(uuid(rs, "id"), rs.getString("first_name"), rs.getString("last_name"), rs.getString("email"),
                rs.getTimestamp("email_verified_at") != null, rs.getString("google_subject") != null,
                rs.getTimestamp("disabled_at") != null, rs.getString("platform_role"), instant(rs, "last_login_at"),
                instant(rs, "created_at"), rs.getString("locale"));
    }

    /** Motif LIKE « contient », jokers de la saisie neutralisés ; null si la recherche est vide. */
    static String like(String query) {
        if (query == null || query.isBlank()) return null;
        String escaped = query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : UUID.fromString(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }
}
