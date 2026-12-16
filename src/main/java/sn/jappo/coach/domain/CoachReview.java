package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Un avis laissé sur un coach après une séance réservée et passée (étape 47). Une seule par
 * réservation ; il appartient à la personne, hors de toute structure.
 */
@Entity
@Table(name = "coach_review")
public class CoachReview extends BaseEntity {

    public static final int MIN_RATING = 1;
    public static final int MAX_RATING = 5;
    public static final int COMMENT_MAX = 1000;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "booking_id", nullable = false, updatable = false)
    private UUID bookingId;

    @Column(name = "author_user_id", nullable = false, updatable = false)
    private UUID authorUserId;

    @Column(nullable = false)
    private int rating;

    @Column(length = COMMENT_MAX)
    private String comment;

    @Column(name = "hidden_at")
    private Instant hiddenAt;

    protected CoachReview() {
    }

    public CoachReview(UUID organizationId, UUID bookingId, UUID authorUserId, int rating, String comment) {
        if (rating < MIN_RATING || rating > MAX_RATING) throw new IllegalArgumentException("rating");
        this.organizationId = organizationId;
        this.bookingId = bookingId;
        this.authorUserId = authorUserId;
        this.rating = rating;
        this.comment = comment;
    }

    public void setHidden(boolean hidden, Instant now) {
        this.hiddenAt = hidden ? (hiddenAt == null ? now : hiddenAt) : null;
    }

    public UUID getOrganizationId() { return organizationId; }
    public UUID getBookingId() { return bookingId; }
    public UUID getAuthorUserId() { return authorUserId; }
    public int getRating() { return rating; }
    public String getComment() { return comment; }
    public Instant getHiddenAt() { return hiddenAt; }
}
