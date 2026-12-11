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

    /**
     * Type de structure d'accompagnement (profil). COACH : l'espace d'un coach indépendant, dont il est
     * l'admin ; on n'y entre et n'en sort pas par le profil.
     */
    public enum Type { INCUBATOR, ACCELERATOR, TIERS_LIEU, NGO, UNIVERSITY, PUBLIC, OTHER, COACH }

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 80)
    private String slug;

    @Column(length = 1000)
    private String description;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "org_type", length = 30)
    private Type type;

    @Column(name = "founded_year")
    private Short foundedYear;

    @Column(length = 254)
    private String email;

    @Column(length = 30)
    private String phone;

    private String website;

    @Column(name = "linkedin_url")
    private String linkedinUrl;

    @Column(length = 255)
    private String address;

    @Column(name = "country_code", length = 2, columnDefinition = "char(2)")
    private String countryCode;

    @Column(length = 100)
    private String city;

    @Column(name = "logo_file_id")
    private UUID logoFileId;

    @Column(nullable = false, length = 64)
    private String timezone = "Africa/Dakar";

    /** Langue des invitations et des comptes qu'elles créent, quand rien d'autre ne la précise. */
    @Column(name = "default_locale", nullable = false, length = 10)
    private String defaultLocale = "fr";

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

    /** Type, année de création, page LinkedIn et adresse (null : non renseigné). */
    public void updateDetails(Type type, Integer foundedYear, String linkedinUrl, String address) {
        this.type = type;
        this.foundedYear = foundedYear == null ? null : foundedYear.shortValue();
        this.linkedinUrl = linkedinUrl;
        this.address = address;
    }

    public void setLogo(UUID fileId) { this.logoFileId = fileId; }

    public void setDefaultLocale(String locale) { this.defaultLocale = locale; }

    public String getDefaultLocale() { return defaultLocale; }

    public void updateThresholds(int stalledThresholdDays, int reviewDelayDays) {
        this.stalledThresholdDays = (short) stalledThresholdDays;
        this.reviewDelayDays = (short) reviewDelayDays;
    }

    /** Suspendue par la plateforme : ses membres ne peuvent plus y entrer (OrganizationContextFilter). */
    public void suspend(Instant at) {
        if (suspendedAt == null) suspendedAt = at;
    }

    public void reactivate() {
        suspendedAt = null;
    }

    public boolean isSuspended() {
        return suspendedAt != null;
    }

    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getDescription() { return description; }
    public String getEmail() { return email; }
    public Type getType() { return type; }
    public boolean isCoachSpace() { return type == Type.COACH; }
    public Integer getFoundedYear() { return foundedYear == null ? null : foundedYear.intValue(); }
    public String getLinkedinUrl() { return linkedinUrl; }
    public String getAddress() { return address; }
    public UUID getLogoFileId() { return logoFileId; }
    public String getPhone() { return phone; }
    public String getWebsite() { return website; }
    public String getCountryCode() { return countryCode; }
    public String getCity() { return city; }
    public String getTimezone() { return timezone; }
    public int getStalledThresholdDays() { return stalledThresholdDays; }
    public int getReviewDelayDays() { return reviewDelayDays; }
    public Instant getSuspendedAt() { return suspendedAt; }
}
