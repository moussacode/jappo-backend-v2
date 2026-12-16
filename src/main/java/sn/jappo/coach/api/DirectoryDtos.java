package sn.jappo.coach.api;

import sn.jappo.coach.app.CoachDirectoryService.CoachItem;
import sn.jappo.coach.app.CoachDirectoryService.OfferItem;
import sn.jappo.coach.read.CoachReads.DirectoryCoach;
import sn.jappo.coach.read.CoachReads.PublicCoach;
import sn.jappo.coach.read.CoachReads.PublicOffer;

import java.time.Instant;
import java.util.List;

/** Annuaire « Trouver un coach » (docs/api.md, § 8.20). */
public final class DirectoryDtos {

    private DirectoryDtos() {
    }

    public record DirectoryCoachResponse(String slug, String firstName, String lastName, String activityName,
                                         String headline, String city, String countryCode, List<String> specialities,
                                         List<String> languages, boolean online, boolean onsite, boolean hasPhoto,
                                         int offers, Integer fromPrice, String fromCurrency, boolean hasFree,
                                         boolean freeIntro, Instant nextAt, Double rating, int reviewCount,
                                         String coverKey) {
        public static DirectoryCoachResponse of(CoachItem item) {
            DirectoryCoach d = item.directory();
            PublicCoach c = d.coach();
            return new DirectoryCoachResponse(c.slug(), c.firstName(), c.lastName(), c.activityName(), c.headline(),
                    c.city(), c.countryCode(), c.specialities(), c.languages(), c.online(), c.onsite(),
                    c.photoFileId() != null, d.offers(), d.fromPrice(), d.fromCurrency(), d.hasFree(), d.freeIntro(),
                    d.nextAt(), item.rating().count() == 0 ? null : item.rating().average(), item.rating().count(),
                    OfferDtos.keyOf(c.coverFileId()));
        }
    }

    public record DirectoryOfferResponse(String slug, String kind, String title, String summary, boolean online,
                                         String location, int durationMinutes, Integer priceAmount, String currency,
                                         int capacity, Instant nextAt, OfferDtos.PublicCoachCard coach, Double rating,
                                         int reviewCount, String coverKey, String speciality) {
        public static DirectoryOfferResponse of(OfferItem item) {
            PublicOffer o = item.offer();
            return new DirectoryOfferResponse(o.slug(), o.kind(), o.title(), o.summary(), o.online(), o.location(),
                    o.durationMinutes(), o.priceAmount(), o.currency(), o.capacity(), item.nextAt(),
                    new OfferDtos.PublicCoachCard(o.coachSlug(), o.coachFirstName(), o.coachLastName(), o.activityName(),
                            o.coachHasPhoto()), item.rating().count() == 0 ? null : item.rating().average(),
                    item.rating().count(), OfferDtos.keyOf(o.coverFileId()),
                    item.coach() == null || item.coach().specialities().isEmpty() ? null : item.coach().specialities().get(0));
        }
    }
}
