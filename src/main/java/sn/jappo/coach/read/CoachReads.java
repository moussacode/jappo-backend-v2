package sn.jappo.coach.read;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import sn.jappo.coach.domain.CoachProfile;

import java.sql.ResultSet;
import java.sql.SQLException;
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
}
