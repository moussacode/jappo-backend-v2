package sn.jappo.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * La structure : frontière d'isolation des données. Elle n'est pas elle-même une
 * entité « de structure » (c'est la racine) ; son accès passe par l'adhésion vérifiée.
 */
@Entity
@Table(name = "organization")
public class Organization extends BaseEntity {

    public static final int STALLED_MIN = 3, STALLED_MAX = 180, REVIEW_MIN = 1, REVIEW_MAX = 30;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 80)
    private String slug;

    @Column(length = 1000)
    private String description;

    @Column(length = 254)
    private String email;

    @Column(length = 30)
    private String phone;

    private String website;

    @Column(name = "country_code", length = 2, columnDefinition = "char(2)")
    private String countryCode;

    @Column(length = 100)
    private String city;

    @Column(name = "logo_file_id")
    private UUID logoFileId;

    @Column(nullable = false, length = 64)
    private String timezone = "Africa/Dakar";

    @Column(name = "stalled_threshold_days", nullable = false)
    private short stalledThresholdDays = 21;

    @Column(name = "review_delay_days", nullable = false)
    private short reviewDelayDays = 5;

    @Column(name = "suspended_at")
    private Instant suspendedAt;

    protected Organization() {
    }

    public Organization(String name, String slug) {
        this.name = name.strip();
        this.slug = slug;
    }

    public void updateProfile(String name, String description, String email, String phone, String website,
                              String countryCode, String city, String timezone) {
        this.name = name.strip();
        this.description = description;
        this.email = email;
        this.phone = phone;
        this.website = website;
        this.countryCode = countryCode;
        this.city = city;
        this.timezone = timezone;
    }

    public void updateThresholds(int stalledThresholdDays, int reviewDelayDays) {
        this.stalledThresholdDays = (short) stalledThresholdDays;
        this.reviewDelayDays = (short) reviewDelayDays;
    }

    public boolean isSuspended() {
        return suspendedAt != null;
    }

    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getDescription() { return description; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getWebsite() { return website; }
    public String getCountryCode() { return countryCode; }
    public String getCity() { return city; }
    public String getTimezone() { return timezone; }
    public int getStalledThresholdDays() { return stalledThresholdDays; }
    public int getReviewDelayDays() { return reviewDelayDays; }
    public Instant getSuspendedAt() { return suspendedAt; }
}
