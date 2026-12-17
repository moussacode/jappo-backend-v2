package sn.jappo.coach.app;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.coach.domain.CoachRepositories.CoachReviewRepository;
import sn.jappo.coach.domain.CoachReview;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.read.ReviewReads;
import sn.jappo.coach.read.ReviewReads.PublicReview;
import sn.jappo.coach.read.ReviewReads.Rating;
import sn.jappo.coach.read.ReviewReads.Reviewable;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.mail.MailText;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Avis sur les coachs (étape 47, docs/api.md § 8.23). Comme sur Airbnb : seule la personne qui a
 * réservé une séance, une fois la séance passée, peut noter le coach, une fois par réservation.
 */
@Service
public class CoachReviewService {

    /** Avis montrés sur la page publique d'un coach. */
    public static final int PUBLIC_LIMIT = 30;

    /** La page d'avis d'un coach : sa note et les derniers avis. */
    public record CoachReviews(Rating rating, List<PublicReview> reviews) {
    }

    private final CoachReviewRepository reviews;
    private final ReviewReads reads;
    private final CoachReads coaches;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final AppProperties properties;
    private final Clock clock;

    public CoachReviewService(CoachReviewRepository reviews, ReviewReads reads, CoachReads coaches, Mailer mailer,
                              RateLimiter rateLimiter, AppProperties properties, Clock clock) {
        this.reviews = reviews;
        this.reads = reads;
        this.coaches = coaches;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.clock = clock;
    }

    /** Laisse un avis sur une réservation passée, prise avec l'adresse de la personne. */
    public CoachReview review(UUID userId, String email, UUID bookingId, int rating, String comment) {
        rateLimiter.check("coach-review:" + userId, 20, Duration.ofDays(1));
        if (rating < CoachReview.MIN_RATING || rating > CoachReview.MAX_RATING) {
            throw ApiException.invalid("rating", "RANGE", "error.review.rating");
        }
        String text = comment == null || comment.isBlank() ? null : comment.strip();
        if (text != null && text.length() > CoachReview.COMMENT_MAX) {
            throw ApiException.invalid("comment", "TOO_LONG", "error.review.comment", "max", CoachReview.COMMENT_MAX);
        }
        String address = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        Reviewable booking = reads.reviewable(bookingId, userId, address).orElseThrow(ApiException::notFound);
        if (!"CONFIRMED".equals(booking.status()) || booking.slotCancelled()) {
            throw ApiException.conflict("NOT_REVIEWABLE", "error.review.cancelled");
        }
        if (booking.endsAt().isAfter(clock.instant())) throw ApiException.conflict("TOO_EARLY", "error.review.tooEarly");
        if (booking.reviewed()) throw ApiException.conflict("ALREADY_REVIEWED", "error.review.already");
        CoachReview saved;
        try {
            saved = reviews.saveAndFlush(new CoachReview(booking.organizationId(), bookingId, userId, rating, text));
        } catch (DataIntegrityViolationException raced) {
            throw ApiException.conflict("ALREADY_REVIEWED", "error.review.already");
        }
        notifyCoach(booking, rating);
        return saved;
    }

    /** Note et avis visibles d'un coach publié. */
    public CoachReviews forCoach(String slug) {
        UUID organizationId = coaches.published(slug).orElseThrow(ApiException::notFound).organizationId();
        return new CoachReviews(reads.rating(organizationId), reads.forCoach(organizationId, PUBLIC_LIMIT));
    }

    /** Console de la plateforme : masque ou rétablit un avis abusif. Rend le début du commentaire, pour le journal. */
    @Transactional
    public String setHidden(UUID reviewId, boolean hidden) {
        CoachReview review = reviews.findById(reviewId).orElseThrow(ApiException::notFound);
        review.setHidden(hidden, clock.instant());
        String comment = review.getComment();
        return review.getRating() + "/5" + (comment == null ? "" : " · " + (comment.length() > 60 ? comment.substring(0, 60) + "…" : comment));
    }

    private void notifyCoach(Reviewable booking, int rating) {
        CoachReads.CoachContact coach = coaches.coachContact(booking.organizationId()).orElse(null);
        if (coach == null) return;
        String lang = Languages.orDefault(coach.locale());
        mailer.send(coach.email(), Messages.in(lang, "mail.review.coachNew.subject", "title", booking.offerTitle()),
                MailText.body(lang, coach.firstName(), "mail.review.coachNew.body", "rating", rating,
                        "title", booking.offerTitle(), "url", properties.frontendUrl()));
    }
}
