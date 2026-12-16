package sn.jappo.coach.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.coach.app.CoachOfferService.OfferView;
import sn.jappo.coach.app.CoachOfferService.PublicOfferItem;
import sn.jappo.coach.app.CoachOfferService.PublicOfferPage;
import sn.jappo.coach.domain.CoachOffer;
import sn.jappo.coach.domain.OfferSlot;
import sn.jappo.coach.read.CoachReads.PublicOffer;
import sn.jappo.coach.read.CoachReads.PublicSlot;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Offres et créneaux d'un coach (docs/api.md, § 8.18). */
public final class OfferDtos {

    private OfferDtos() {
    }

    /**
     * Version de l'image de couverture, ajoutée à son adresse pour que le navigateur reprenne la
     * nouvelle quand elle change (null : pas d'image, l'écran montre une illustration).
     */
    static String keyOf(UUID fileId) {
        return fileId == null ? null : fileId.toString().substring(0, 8);
    }

    public record CoverRequest(@NotNull UUID fileId) {
    }

    /** Durée : 15 minutes à 52 semaines (un programme se compte en semaines à l'écran). */
    public record OfferRequest(
            CoachOffer.Kind kind,
            @NotBlank @Size(max = 150) String title,
            @Size(max = 300) String summary,
            @Size(max = 5000) String description,
            boolean online,
            @Size(max = 255) String location,
            @Min(15) @Max(524160) int durationMinutes,
            @Min(0) @Max(100_000_000) Integer priceAmount,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @Min(1) @Max(CoachOffer.MAX_CAPACITY) int capacity) {
    }

    public record StatusRequest(@NotNull CoachOffer.Status status) {
    }

    public record SlotsRequest(@NotNull @Size(min = 1, max = 52) List<@NotNull Instant> startsAt) {
    }

    public record SlotResponse(UUID id, Instant startsAt, Instant endsAt, int capacity, int seatsTaken, boolean cancelled) {
        static SlotResponse of(OfferSlot s) {
            return new SlotResponse(s.getId(), s.getStartsAt(), s.getEndsAt(), s.getCapacity(), s.getSeatsTaken(), s.isCancelled());
        }
    }

    public record OfferResponse(UUID id, String kind, String slug, String title, String summary, String description,
                                boolean online, String location, int durationMinutes, Integer priceAmount,
                                String currency, int capacity, String status, Instant publishedAt, boolean hidden,
                                long upcomingSlots, Instant nextAt, List<SlotResponse> slots, String coverKey) {
        public static OfferResponse of(OfferView v, Instant now, boolean withSlots) {
            CoachOffer o = v.offer();
            Instant next = v.slots().stream().filter(s -> !s.isCancelled() && s.getStartsAt().isAfter(now))
                    .map(OfferSlot::getStartsAt).min(Instant::compareTo).orElse(null);
            return new OfferResponse(o.getId(), o.getKind().name(), o.getSlug(), o.getTitle(), o.getSummary(),
                    o.getDescription(), o.isOnline(), o.getLocation(), o.getDurationMinutes(), o.getPriceAmount(),
                    o.getCurrency(), o.getCapacity(), o.getStatus().name(), o.getPublishedAt(), o.getHiddenAt() != null,
                    v.upcoming(now), next, withSlots ? v.slots().stream().map(SlotResponse::of).toList() : List.of(),
                    keyOf(o.getCoverFileId()));
        }
    }

    public record PublicOfferResponse(String slug, String kind, String title, String summary, String description,
                                      boolean online, String location, int durationMinutes, Integer priceAmount,
                                      String currency, int capacity, Instant nextAt, PublicCoachCard coach,
                                      List<PublicSlotResponse> slots, String coverKey) {
        static PublicOfferResponse of(PublicOffer o, Instant nextAt, List<PublicSlot> slots) {
            return new PublicOfferResponse(o.slug(), o.kind(), o.title(), o.summary(), o.description(), o.online(),
                    o.location(), o.durationMinutes(), o.priceAmount(), o.currency(), o.capacity(), nextAt,
                    new PublicCoachCard(o.coachSlug(), o.coachFirstName(), o.coachLastName(), o.activityName(), o.coachHasPhoto()),
                    slots.stream().map(s -> new PublicSlotResponse(s.id(), s.startsAt(), s.endsAt(),
                            Math.max(0, s.capacity() - s.seatsTaken()))).toList(), keyOf(o.coverFileId()));
        }

        public static PublicOfferResponse of(PublicOfferPage page) {
            Instant next = page.slots().stream().filter(s -> s.seatsTaken() < s.capacity())
                    .map(PublicSlot::startsAt).findFirst().orElse(null);
            return of(page.offer(), next, page.slots());
        }

        public static PublicOfferResponse of(PublicOfferItem item) {
            return of(item.offer(), item.nextAt(), List.of());
        }
    }

    /** Le coach d'une offre ; slug nul si sa page n'est pas publiée. */
    public record PublicCoachCard(String slug, String firstName, String lastName, String activityName, boolean hasPhoto) {
    }

    public record PublicSlotResponse(UUID id, Instant startsAt, Instant endsAt, int seatsLeft) {
    }
}
