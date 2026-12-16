package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Profil public d'un coach indépendant : la page qu'il partage (/c/{slug}). Un par espace de coach.
 * Les spécialités et les langues sont des codes, jamais des libellés.
 */
@Entity
@Table(name = "coach_profile")
public class CoachProfile extends TenantEntity {

    public enum Speciality {
        IDEATION, BUSINESS_MODEL, MARKETING, SALES, FINANCE, FUNDRAISING, LEGAL, DIGITAL, PRODUCT,
        PITCH, LEADERSHIP, HR, IMPACT, AGRIBUSINESS
    }

    /** Langues d'accompagnement proposées (codes ISO 639). */
    public static final List<String> LANGUAGES = List.of("fr", "en", "wo", "zdj", "ff", "ar", "pt", "es", "mg", "sw");

    public static final int MAX_SPECIALITIES = 5;

    @Column(nullable = false, length = 60)
    private String slug;

    @Column(length = 160)
    private String headline;

    @Column(columnDefinition = "TEXT")
    private String bio;

    @Column(length = 100)
    private String city;

    @Column(name = "country_code", length = 2, columnDefinition = "char(2)")
    private String countryCode;

    @Column(nullable = false, length = 400)
    private String specialities = "";

    @Column(nullable = false, length = 100)
    private String languages = "";

    @Column(nullable = false)
    private boolean online = true;

    @Column(nullable = false)
    private boolean onsite;

    @Column(length = 30)
    private String whatsapp;

    @Column(name = "linkedin_url")
    private String linkedinUrl;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "hidden_at")
    private Instant hiddenAt;

    /** « Coach à la une » de l'annuaire, choisi par l'équipe de la plateforme (étape 51). */
    @Column(name = "featured_from")
    private Instant featuredFrom;

    @Column(name = "featured_until")
    private Instant featuredUntil;

    /** Image de couverture de la page et de la carte du coach ; sans elle, une illustration selon sa spécialité. */
    @Column(name = "cover_file_id")
    private UUID coverFileId;

    protected CoachProfile() {
    }

    public CoachProfile(String slug) {
        this.slug = slug;
    }

    public record Details(String slug, String headline, String bio, String city, String countryCode,
                          Collection<Speciality> specialities, Collection<String> languages, boolean online,
                          boolean onsite, String whatsapp, String linkedinUrl) {
    }

    public void update(Details d) {
        this.slug = d.slug();
        this.headline = d.headline();
        this.bio = d.bio();
        this.city = d.city();
        this.countryCode = d.countryCode();
        this.specialities = String.join(",", d.specialities().stream().map(Enum::name).distinct().toList());
        this.languages = String.join(",", d.languages().stream().distinct().toList());
        this.online = d.online();
        this.onsite = d.onsite();
        this.whatsapp = d.whatsapp();
        this.linkedinUrl = d.linkedinUrl();
    }

    /** Publier rend la page visible à qui a le lien (et, plus tard, dans l'annuaire). */
    public void publish(boolean published, Instant now) {
        if (published && publishedAt == null) publishedAt = now;
        if (!published) publishedAt = null;
    }

    public String getSlug() { return slug; }
    public String getHeadline() { return headline; }
    public String getBio() { return bio; }
    public String getCity() { return city; }
    public String getCountryCode() { return countryCode; }
    public List<String> getSpecialities() { return split(specialities); }
    public List<String> getLanguages() { return split(languages); }
    public boolean isOnline() { return online; }
    public boolean isOnsite() { return onsite; }
    public String getWhatsapp() { return whatsapp; }
    public String getLinkedinUrl() { return linkedinUrl; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getHiddenAt() { return hiddenAt; }
    public UUID getCoverFileId() { return coverFileId; }

    public void setCover(UUID fileId) {
        this.coverFileId = fileId;
    }

    /** Masqué par l'équipe de la plateforme (console) : disparaît des pages publiques et de l'annuaire. */
    public void setHidden(boolean hidden, Instant now) {
        hiddenAt = hidden ? (hiddenAt == null ? now : hiddenAt) : null;
    }
    public boolean isPublished() { return publishedAt != null; }

    /** À la une jusqu'à `until` ; null retire la mise en avant. */
    public void setFeatured(Instant until, Instant now) {
        featuredFrom = until == null ? null : now;
        featuredUntil = until;
    }

    public static List<String> split(String codes) {
        return codes == null || codes.isBlank() ? List.of() : Arrays.asList(codes.split(","));
    }
}
