package sn.jappo.coach.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import sn.jappo.coach.app.CoachInquiryService;
import sn.jappo.coach.app.CoachInquiryService.CoachSide;
import sn.jappo.coach.domain.ClientProfile;
import sn.jappo.coach.domain.CoachConversation;
import sn.jappo.coach.domain.CoachMessage;
import sn.jappo.coach.read.CoachReads.ClientConversation;
import sn.jappo.coach.read.CoachReads.Person;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Échanges entre une personne inscrite et un coach (docs/api.md, § 8.21). */
public final class InquiryDtos {

    private InquiryDtos() {
    }

    public record StartRequest(@NotBlank @Size(max = 80) String coachSlug,
                               @NotBlank @Size(max = CoachInquiryService.MAX_LENGTH) String body) {
    }

    public record MessageRequest(@NotBlank @Size(max = CoachInquiryService.MAX_LENGTH) String body) {
    }

    public record BlockRequest(boolean blocked) {
    }

    public record Started(UUID id) {
    }

    public record MessageResponse(UUID id, String author, String body, Instant createdAt) {
        static MessageResponse of(CoachMessage m) {
            return new MessageResponse(m.getId(), m.getAuthor().name(), m.getBody(), m.getCreatedAt());
        }
    }

    /** Vue de la personne : le coach en face. */
    public record ClientConversationResponse(UUID id, String coachSlug, String coachFirstName, String coachLastName,
                                             String activityName, boolean coachHasPhoto, Instant lastMessageAt,
                                             String lastAuthor, String lastPreview, boolean unread, boolean blocked) {
        static ClientConversationResponse of(ClientConversation c) {
            return new ClientConversationResponse(c.id(), c.coachSlug(), c.coachFirstName(), c.coachLastName(),
                    c.activityName(), c.coachHasPhoto(), c.lastMessageAt(), c.lastAuthor(), c.lastPreview(), c.unread(), c.blocked());
        }
    }

    public record ClientThreadResponse(ClientConversationResponse conversation, List<MessageResponse> messages) {
        static ClientThreadResponse of(CoachInquiryService.Thread<ClientConversation> t) {
            return new ClientThreadResponse(ClientConversationResponse.of(t.conversation()),
                    t.messages().stream().map(MessageResponse::of).toList());
        }
    }

    /** La fiche projet de la personne, telle qu'elle l'a remplie (étape 46). */
    public record ProjectResponse(String projectName, String summary, String sector, String stage, List<String> needs,
                                  String city, String countryCode) {
        static ProjectResponse of(ClientProfile f) {
            if (f == null || f.getOnboardedAt() == null) return null;
            return new ProjectResponse(f.getProjectName(), f.getSummary(), f.getSector() == null ? null : f.getSector().name(),
                    f.getStage() == null ? null : f.getStage().name(), f.getNeeds(), f.getCity(), f.getCountryCode());
        }
    }

    /** Vue du coach : la personne en face et sa fiche projet (`project` nul si elle ne l'a pas remplie). */
    public record CoachConversationResponse(UUID id, UUID userId, String firstName, String lastName, String email,
                                            Instant lastMessageAt, String lastAuthor, String lastPreview, boolean unread,
                                            boolean blocked, Instant createdAt, ProjectResponse project) {
        static CoachConversationResponse of(CoachSide s) {
            CoachConversation c = s.conversation();
            Person p = s.person();
            return new CoachConversationResponse(c.getId(), c.getUserId(), p == null ? null : p.firstName(),
                    p == null ? null : p.lastName(), p == null ? null : p.email(), c.getLastMessageAt(), c.getLastAuthor().name(),
                    c.getLastPreview(), c.unreadFor(CoachConversation.Side.COACH), c.isBlocked(), c.getCreatedAt(),
                    ProjectResponse.of(s.profile()));
        }
    }

    public record CoachThreadResponse(CoachConversationResponse conversation, List<MessageResponse> messages) {
        static CoachThreadResponse of(CoachInquiryService.Thread<CoachSide> t) {
            return new CoachThreadResponse(CoachConversationResponse.of(t.conversation()),
                    t.messages().stream().map(MessageResponse::of).toList());
        }
    }

    public record Unread(long count) {
    }
}
