package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Une offre d'un coach indépendant (étape 43) : un atelier en groupe, une séance individuelle ou un
 * programme. Elle se réserve par ses créneaux (OfferSlot). Le prix est affiché, pas encore payé.
 */
@Entity
@Table(name = "coach_offer")
public class CoachOffer extends TenantEntity {

    public enum Kind { WORKSHOP, ONE_TO_ONE, PROGRAM }

    public enum Status { DRAFT, PUBLISHED, ARCHIVED }

    public static final int MAX_CAPACITY = 500;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    @Column(nullable = false, length = 80)
    private String slug;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(length = 300)
    private String summary;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false)
    private boolean online = true;

    @Column(length = 255)
    private String location;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Column(name = "price_amount")
    private Integer priceAmount;

    @Column(nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency = "XOF";

    @Column(nullable = false)
    private int capacity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.DRAFT;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "hidden_at")
    private Instant hiddenAt;

    /** Image de couverture (cartes et page de l'offre) ; sans elle, une illustration selon le type. */
    @Column(name = "cover_file_id")
    private UUID coverFileId;

    protected CoachOffer() {
    }

    public CoachOffer(Kind kind, String slug) {
        this.kind = kind;
        this.slug = slug;
    }

    public record Details(String title, String summary, String description, boolean online, String location,
                          int durationMinutes, Integer priceAmount, String currency, int capacity) {
    }

    public void update(Details d) {
        this.title = d.title();
        this.summary = d.summary();
        this.description = d.description();
        this.online = d.online();
        this.location = d.location();
        this.durationMinutes = d.durationMinutes();
        this.priceAmount = d.priceAmount();
        this.currency = d.currency();
        // Une séance individuelle se vit à deux : une place par créneau.
        this.capacity = kind == Kind.ONE_TO_ONE ? 1 : d.capacity();
    }

    public void changeStatus(Status next, Instant now) {
        if (next == Status.PUBLISHED && publishedAt == null) publishedAt = now;
        this.status = next;
    }

    public Kind getKind() { return kind; }
    public String getSlug() { return slug; }
    public String getTitle() { return title; }
    public String getSummary() { return summary; }
    public String getDescription() { return description; }
    public boolean isOnline() { return online; }
    public String getLocation() { return location; }
    public int getDurationMinutes() { return durationMinutes; }
    public Integer getPriceAmount() { return priceAmount; }
    public String getCurrency() { return currency; }
    public int getCapacity() { return capacity; }
    public Status getStatus() { return status; }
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
}
