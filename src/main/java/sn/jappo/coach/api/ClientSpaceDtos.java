package sn.jappo.coach.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.coach.app.ClientSpaceService;
import sn.jappo.coach.domain.ClientProfile;
import sn.jappo.coach.read.CoachReads.ClientBooking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** L'espace d'un entrepreneur inscrit (docs/api.md, § 8.22). */
public final class ClientSpaceDtos {

    private ClientSpaceDtos() {
    }

    public record ProfileRequest(@Size(max = 120) String projectName, @Size(max = 500) String summary,
                                 @Size(max = 30) String sector, @Size(max = 20) String stage,
                                 @Size(max = 10) List<String> needs, @Size(max = 100) String city,
                                 @Size(max = 2) String countryCode) {
        ClientSpaceService.ProfileCommand command() {
            return new ClientSpaceService.ProfileCommand(projectName, summary, sector, stage, needs, city, countryCode);
        }
    }

    /** La fiche projet ; `onboarded` faux tant que les questions d'accueil n'ont pas été vues. */
    public record ProfileResponse(String projectName, String summary, String sector, String stage, List<String> needs,
                                  String city, String countryCode, boolean onboarded) {
        static final ProfileResponse EMPTY = new ProfileResponse(null, null, null, null, List.of(), null, null, false);

        static ProfileResponse of(ClientProfile p) {
            if (p == null) return EMPTY;
            return new ProfileResponse(p.getProjectName(), p.getSummary(), p.getSector() == null ? null : p.getSector().name(),
                    p.getStage() == null ? null : p.getStage().name(), p.getNeeds(), p.getCity(), p.getCountryCode(),
                    p.getOnboardedAt() != null);
        }
    }

    public record BookingResponse(UUID id, String status, String cancelledBy, String offerSlug, String offerTitle,
                                  String offerKind, boolean online, String location, Instant startsAt, Instant endsAt,
                                  String coachSlug, String coachFirstName, String coachLastName, String activityName,
                                  boolean coachHasPhoto, Instant bookedAt, Instant cancellableUntil, boolean cancellable,
                                  Integer myRating, boolean reviewable, UUID slotId, Integer amount, String currency,
                                  Instant holdUntil, Instant paidAt, boolean payable) {
        static BookingResponse of(ClientSpaceService.MyBooking m) {
            ClientBooking b = m.booking();
            // Un créneau annulé par le coach : la réservation l'est aussi, même si l'état n'a pas suivi.
            String status = b.slotCancelled() ? "CANCELLED" : b.status();
            String by = b.slotCancelled() && b.cancelledBy() == null ? "COACH" : b.cancelledBy();
            return new BookingResponse(b.id(), status, by, b.offerSlug(), b.offerTitle(), b.offerKind(), b.online(),
                    b.location(), b.startsAt(), b.endsAt(), b.coachSlug(), b.coachFirstName(), b.coachLastName(),
                    b.activityName(), b.coachHasPhoto(), b.bookedAt(), m.cancellableUntil(), m.cancellable(), m.myRating(),
                    m.reviewable(), b.slotId(), b.amount(), b.currency(), b.holdUntil(), b.paidAt(), m.payable());
        }
    }

    /** Un avis : la note (1 à 5) et, si on veut, quelques mots. */
    public record ReviewRequest(@NotNull Integer rating, @Size(max = 1000) String comment) {
    }

    public record ReviewResponse(UUID id, int rating) {
    }

    /** Un coach proposé : la carte de l'annuaire et la raison (NEED, SECTOR, TOP_RATED ou null) avec ses codes. */
    public record SuggestionResponse(DirectoryDtos.DirectoryCoachResponse coach, String reason, List<String> codes) {
        static SuggestionResponse of(ClientSpaceService.Suggestion s) {
            return new SuggestionResponse(DirectoryDtos.DirectoryCoachResponse.of(s.coach()),
                    s.reason() == null ? null : s.reason().name(), s.codes());
        }
    }
}
