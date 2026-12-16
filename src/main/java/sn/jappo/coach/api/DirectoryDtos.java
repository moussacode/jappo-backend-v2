package sn.jappo.coach.api;

import sn.jappo.coach.app.CoachDirectoryService.CoachItem;
import sn.jappo.coach.app.CoachDirectoryService.OfferItem;
import sn.jappo.coach.read.CoachReads.DirectoryCoach;
import sn.jappo.coach.read.CoachReads.PublicCoach;
import sn.jappo.coach.read.CoachReads.PublicOffer;

import sn.jappo.coach.app.CoachDirectoryService.AgendaItem;
import sn.jappo.coach.app.CoachDirectoryService.FeaturedItem;
import sn.jappo.coach.read.CoachReads.CoachProof;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

    /** Ce qu'un coach a déjà fait sur JAPPO : la ligne de chiffres sous son nom. */
    public record CoachProofResponse(int sessions, int people, Instant since) {
        public static CoachProofResponse of(CoachProof p) {
            return new CoachProofResponse(p.sessions(), p.people(), p.since());
        }
    }

    public record FeaturedCoachResponse(DirectoryCoachResponse coach, CoachProofResponse proof) {
        public static FeaturedCoachResponse of(FeaturedItem item) {
            return new FeaturedCoachResponse(DirectoryCoachResponse.of(item.coach()), CoachProofResponse.of(item.proof()));
        }
    }

    /** Une date de l'agenda et l'offre qu'elle porte. */
    public record AgendaItemResponse(UUID slotId, Instant startsAt, Instant endsAt, int seatsLeft, int capacity,
                                     DirectoryOfferResponse offer) {
        public static AgendaItemResponse of(AgendaItem item) {
            var s = item.slot();
            return new AgendaItemResponse(s.id(), s.startsAt(), s.endsAt(), Math.max(0, s.capacity() - s.seatsTaken()),
                    s.capacity(), DirectoryOfferResponse.of(item.offer()));
        }
    }
}
