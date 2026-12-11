package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Fiche projet d'un entrepreneur inscrit (étape 46) : à la personne, pas à une structure.
 * Les coachs à qui il écrit la voient ; elle sert aussi à lui proposer des coachs.
 * Secteur, stade et besoins sont des codes, jamais des libellés.
 */
@Entity
@Table(name = "client_profile")
public class ClientProfile extends BaseEntity {

    public enum Sector {
        AGRICULTURE, FOOD, TECH, HEALTH, EDUCATION, COMMERCE, CRAFT, FASHION, TOURISM, ENERGY,
        ENVIRONMENT, FINANCE, MEDIA, TRANSPORT, SERVICES, OTHER
    }

    public enum Stage { IDEA, LAUNCH, GROWTH }

    public static final int MAX_NEEDS = 3;

    /** Ce que la personne renseigne ; tout est facultatif. */
    public record Details(String projectName, String summary, Sector sector, Stage stage,
                          Collection<CoachProfile.Speciality> needs, String city, String countryCode) {
    }

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "project_name", length = 120)
    private String projectName;

    @Column(length = 500)
    private String summary;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private Sector sector;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Stage stage;

    @Column(nullable = false, length = 200)
    private String needs = "";

    @Column(length = 100)
    private String city;

    @Column(name = "country_code", length = 2, columnDefinition = "char(2)")
    private String countryCode;

    @Column(name = "onboarded_at")
    private Instant onboardedAt;

    protected ClientProfile() {
    }

    public ClientProfile(UUID userId) {
        this.userId = userId;
    }

    public void update(Details d, Instant now) {
        this.projectName = d.projectName();
        this.summary = d.summary();
        this.sector = d.sector();
        this.stage = d.stage();
        this.needs = String.join(",", d.needs().stream().map(Enum::name).distinct().toList());
        this.city = d.city();
        this.countryCode = d.countryCode();
        if (onboardedAt == null) onboardedAt = now;
    }

    public UUID getUserId() { return userId; }
    public String getProjectName() { return projectName; }
    public String getSummary() { return summary; }
    public Sector getSector() { return sector; }
    public Stage getStage() { return stage; }
    public List<String> getNeeds() { return needs.isEmpty() ? List.of() : Arrays.asList(needs.split(",")); }
    public String getCity() { return city; }
    public String getCountryCode() { return countryCode; }
    public Instant getOnboardedAt() { return onboardedAt; }
}
