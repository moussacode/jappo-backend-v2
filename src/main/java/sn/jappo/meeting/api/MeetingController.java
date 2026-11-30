package sn.jappo.meeting.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.app.People;
import sn.jappo.meeting.app.LiveKitTokens;
import sn.jappo.meeting.app.MeetingGuestService;
import sn.jappo.meeting.app.MeetingService;
import sn.jappo.meeting.app.MeetingService.View;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.meeting.domain.MeetingGuest;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Séances (docs/api.md, § 8.8). */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class MeetingController {

    /** Plage de dates d'une liste : au plus un an et demi. */
    private static final Duration MAX_RANGE = Duration.ofDays(550);

    public record PlanRequest(@NotBlank @Size(max = 200) String title, @Size(max = 5000) String description,
                              Instant startsAt, @NotNull @Min(5) @Max(480) Integer durationMinutes,
                              @NotNull Meeting.Mode mode, @Size(max = 255) String location, Meeting.Audience audience) {
        MeetingService.Plan plan() {
            return new MeetingService.Plan(title, description, startsAt, durationMinutes, mode, location, audience);
        }
    }

    public record CreateRequest(@NotNull @Valid PlanRequest plan, UUID cohortId, UUID enrollmentId, UUID cohortActivityId,
                                @NotNull @Size(max = MeetingService.MAX_PARTICIPANTS) Set<UUID> participantIds,
                                Meeting.Kind kind,
                                @Size(max = MeetingGuestService.MAX_GUEST_EMAILS) List<@Size(max = 254) String> guestEmails) {
    }

    public record GuestEmailsRequest(@NotNull @Size(max = MeetingGuestService.MAX_GUEST_EMAILS) List<@Size(max = 254) String> emails) {
    }

    public record GuestResponse(UUID id, String name, String email, MeetingGuest.Status status, Instant requestedAt, Instant attendedAt) {
        static GuestResponse of(MeetingGuest g) {
            return new GuestResponse(g.getId(), g.getName(), g.getEmail(), g.getStatus(), g.getRequestedAt(), g.getAttendedAt());
        }
    }

    public record ParticipantsRequest(@NotNull @Size(max = MeetingService.MAX_PARTICIPANTS) Set<UUID> participantIds) {
    }

    public record SummaryRequest(@Size(max = 20000) String summary) {
    }

    public record AttendanceRequest(@NotNull Boolean present) {
    }

    public record PersonRef(UUID memberId, String firstName, String lastName, MemberRole role) {
    }

    public record ParticipantResponse(UUID memberId, String firstName, String lastName, MemberRole role, Instant attendedAt) {
    }

    public record Context(UUID cohortId, String cohortName, UUID programId, String programTitle, UUID enrollmentId,
                          String projectName, UUID cohortActivityId, String activityTitle) {
    }

    public record MeetingResponse(UUID id, String title, String description, Instant startsAt, Instant endsAt, int durationMinutes,
                                  Meeting.Mode mode, String location, Meeting.Audience audience, Meeting.Status status, PersonRef host,
                                  List<ParticipantResponse> participants, Context context, String summary,
                                  Instant cancelledAt, Instant joinOpensAt, boolean canManage, boolean canJoin,
                                  boolean canEnter, Meeting.Kind kind, Instant endedAt, Instant closesAt, String joinCode,
                                  boolean canAdmit, List<GuestResponse> guests) {
    }

    public record CandidateResponse(UUID memberId, String firstName, String lastName, MemberRole role, String projectName) {
    }

    public record JoinResponse(String url, String token) {
    }

    private final MeetingService meetings;

    public MeetingController(MeetingService meetings) {
        this.meetings = meetings;
    }

    @Operation(summary = "Séances", description = "Celles qui ne sont pas terminées avant `from` (par défaut : maintenant) et "
            + "commencent avant `to` (par défaut : un an plus tard), par date. Filtres `cohortId`, `enrollmentId`. L'admin voit "
            + "tout ; un coach, ses séances et, avec un filtre sur une de ses cohortes, toutes celles de la cohorte ; "
            + "un entrepreneur, celles où il est invité.")
    @Authorize(Action.MEETING_VIEW)
    @GetMapping("/meetings")
    public Map<String, List<MeetingResponse>> list(@PathVariable UUID orgId,
                                                   @RequestParam(required = false) Instant from,
                                                   @RequestParam(required = false) Instant to,
                                                   @RequestParam(required = false) UUID cohortId,
                                                   @RequestParam(required = false) UUID enrollmentId) {
        if (from != null && to != null && (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_RANGE) > 0)) {
            throw ApiException.invalid("to", "RANGE", "La période doit être positive et ne pas dépasser 18 mois.");
        }
        return Map.of("items", meetings.list(CurrentMember.require(), from, to, cohortId, enrollmentId).stream()
                .map(MeetingController::response).toList());
    }

    @Operation(summary = "Personnes à inviter", description = "L'équipe (admins, coachs) et les porteurs des projets en cours de la "
            + "cohorte, ou du seul projet choisi ; sans la personne qui planifie.")
    @Authorize(Action.MEETING_PLAN)
    @GetMapping("/meetings/candidates")
    public Map<String, List<CandidateResponse>> candidates(@PathVariable UUID orgId,
                                                           @RequestParam(required = false) UUID cohortId,
                                                           @RequestParam(required = false) UUID enrollmentId) {
        return Map.of("items", meetings.candidates(CurrentMember.require(), cohortId, enrollmentId).stream()
                .map(c -> new CandidateResponse(c.person().memberId(), c.person().firstName(), c.person().lastName(), c.role(),
                        c.projectName()))
                .toList());
    }

    @Operation(summary = "Planifier une séance", description = "En ligne (une salle de visio est créée) ou en présentiel (`location` "
            + "obligatoire). Rattachement facultatif à une cohorte, un projet (`enrollmentId`) ou une activité de type séance. "
            + "L'animateur est la personne qui planifie ; les participants sont prévenus.")
    @Authorize(Action.MEETING_PLAN)
    @PostMapping("/meetings")
    public ResponseEntity<MeetingResponse> create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest body) {
        View view = meetings.create(CurrentMember.require(), body.plan().plan(), body.kind(),
                new MeetingService.Link(body.cohortId(), body.enrollmentId(), body.cohortActivityId()), body.participantIds(),
                body.guestEmails() == null ? List.of() : body.guestEmails());
        return ResponseEntity.status(201).body(response(view));
    }

    @Operation(summary = "Une séance")
    @Authorize(Action.MEETING_VIEW)
    @GetMapping("/meetings/{meetingId}")
    public MeetingResponse get(@PathVariable UUID orgId, @PathVariable UUID meetingId) {
        return response(meetings.get(CurrentMember.require(), meetingId));
    }

    @Operation(summary = "Modifier une séance", description = "Titre, description, horaire, durée, mode, lieu. Les participants sont "
            + "prévenus d'un changement d'horaire ou de lieu.")
    @Authorize(Action.MEETING_MANAGE)
    @PatchMapping("/meetings/{meetingId}")
    public MeetingResponse update(@PathVariable UUID orgId, @PathVariable UUID meetingId, @Valid @RequestBody PlanRequest body) {
        return response(meetings.update(CurrentMember.require(), meetingId, body.plan()));
    }

    @Operation(summary = "Participants", description = "Les personnes ajoutées à une séance à venir sont prévenues.")
    @Authorize(Action.MEETING_MANAGE)
    @PutMapping("/meetings/{meetingId}/participants")
    public MeetingResponse participants(@PathVariable UUID orgId, @PathVariable UUID meetingId,
                                        @Valid @RequestBody ParticipantsRequest body) {
        return response(meetings.replaceParticipants(CurrentMember.require(), meetingId, body.participantIds()));
    }

    @Operation(summary = "Présence d'un participant", description = "Cochée automatiquement à la première entrée dans la salle ; "
            + "l'animateur la corrige (séance en présentiel). Seulement une fois la séance commencée.")
    @Authorize(Action.MEETING_MANAGE)
    @PutMapping("/meetings/{meetingId}/attendance/{memberId}")
    public MeetingResponse attendance(@PathVariable UUID orgId, @PathVariable UUID meetingId, @PathVariable UUID memberId,
                                      @Valid @RequestBody AttendanceRequest body) {
        return response(meetings.markAttendance(CurrentMember.require(), meetingId, memberId, body.present()));
    }

    @Operation(summary = "Compte rendu", description = "Visible par tous les participants. Vide : supprimé.")
    @Authorize(Action.MEETING_MANAGE)
    @PutMapping("/meetings/{meetingId}/summary")
    public MeetingResponse summary(@PathVariable UUID orgId, @PathVariable UUID meetingId, @Valid @RequestBody SummaryRequest body) {
        return response(meetings.writeSummary(CurrentMember.require(), meetingId, body.summary()));
    }

    @Operation(summary = "Annuler une séance", description = "Les participants sont prévenus. Une séance terminée ne s'annule plus.")
    @Authorize(Action.MEETING_MANAGE)
    @PostMapping("/meetings/{meetingId}/cancel")
    public MeetingResponse cancel(@PathVariable UUID orgId, @PathVariable UUID meetingId) {
        return response(meetings.cancel(CurrentMember.require(), meetingId));
    }

    @Operation(summary = "Entrer dans la salle", description = "Jeton LiveKit et adresse du serveur. Ouvert 15 minutes avant le début "
            + "et jusqu'à 15 minutes après la fin (sinon 409) ; la première entrée d'un participant vaut présence.")
    @Authorize(Action.MEETING_JOIN)
    @PostMapping("/meetings/{meetingId}/join")
    public JoinResponse join(@PathVariable UUID orgId, @PathVariable UUID meetingId) {
        LiveKitTokens.Access access = meetings.join(CurrentMember.require(), meetingId);
        return new JoinResponse(access.url(), access.token());
    }

    @Operation(summary = "Terminer pour tous", description = "La salle se ferme pour tout le monde ; plus personne n'y entre.")
    @Authorize(Action.MEETING_MANAGE)
    @PostMapping("/meetings/{meetingId}/end")
    public MeetingResponse end(@PathVariable UUID orgId, @PathVariable UUID meetingId) {
        return response(meetings.end(CurrentMember.require(), meetingId));
    }

    @Operation(summary = "Personnes extérieures", description = "Invitées par email, en attente à la porte, admises. Pour l'animateur, "
            + "l'admin et les coachs attendus à la séance.")
    @Authorize(Action.MEETING_JOIN)
    @GetMapping("/meetings/{meetingId}/guests")
    public Map<String, List<GuestResponse>> guests(@PathVariable UUID orgId, @PathVariable UUID meetingId) {
        return Map.of("items", meetings.guests(CurrentMember.require(), meetingId).stream().map(GuestResponse::of).toList());
    }

    @Operation(summary = "Faire entrer", description = "Admettre une personne qui attend à la porte.")
    @Authorize(Action.MEETING_JOIN)
    @PostMapping("/meetings/{meetingId}/guests/{guestId}/admit")
    public Map<String, List<GuestResponse>> admit(@PathVariable UUID orgId, @PathVariable UUID meetingId, @PathVariable UUID guestId) {
        return Map.of("items", meetings.decide(CurrentMember.require(), meetingId, guestId, true).stream().map(GuestResponse::of).toList());
    }

    @Operation(summary = "Refuser l'entrée")
    @Authorize(Action.MEETING_JOIN)
    @PostMapping("/meetings/{meetingId}/guests/{guestId}/refuse")
    public Map<String, List<GuestResponse>> refuse(@PathVariable UUID orgId, @PathVariable UUID meetingId, @PathVariable UUID guestId) {
        return Map.of("items", meetings.decide(CurrentMember.require(), meetingId, guestId, false).stream().map(GuestResponse::of).toList());
    }

    @Operation(summary = "Invités par email", description = "Remplace la liste : les nouvelles adresses reçoivent leur lien personnel, "
            + "celles retirées perdent leur invitation (si elles ne sont pas venues).")
    @Authorize(Action.MEETING_MANAGE)
    @PutMapping("/meetings/{meetingId}/guests")
    public MeetingResponse inviteGuests(@PathVariable UUID orgId, @PathVariable UUID meetingId, @Valid @RequestBody GuestEmailsRequest body) {
        return response(meetings.inviteGuests(CurrentMember.require(), meetingId, body.emails()));
    }

    static MeetingResponse response(View v) {
        Meeting m = v.meeting();
        People.Person host = v.people().get(m.getHostMemberId());
        List<ParticipantResponse> participants = v.attendees().stream()
                .map(p -> {
                    People.Person person = v.people().get(p.memberId());
                    return new ParticipantResponse(p.memberId(), person == null ? "Ancien" : person.firstName(),
                            person == null ? "membre" : person.lastName(), v.roles().get(p.memberId()), p.attendedAt());
                })
                .sorted(Comparator.comparing(ParticipantResponse::firstName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(ParticipantResponse::lastName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        Context context = new Context(m.getCohortId(), v.cohort() == null ? null : v.cohort().getName(),
                v.program() == null ? null : v.program().getId(), v.program() == null ? null : v.program().getTitle(),
                m.getEnrollmentId(), v.projectName(), m.getCohortActivityId(), v.activityTitle());
        return new MeetingResponse(m.getId(), m.getTitle(), m.getDescription(), m.getStartsAt(), m.endsAt(), m.getDurationMinutes(),
                m.getMode(), m.getLocation(), m.getAudience(), m.status(v.now()),
                new PersonRef(m.getHostMemberId(), host == null ? "Ancien" : host.firstName(), host == null ? "membre" : host.lastName(),
                        v.roles().get(m.getHostMemberId())),
                participants, context, m.getSummary(), m.getCancelledAt(),
                m.getMode() == Meeting.Mode.ONLINE ? m.getStartsAt().minus(Meeting.JOIN_MARGIN) : null,
                v.canManage(), v.canJoin(), v.canEnter(), m.getKind(), m.getEndedAt(),
                m.getMode() == Meeting.Mode.ONLINE ? m.closesAt() : null, m.getJoinCode(), v.canAdmit(),
                v.guests().stream().map(GuestResponse::of).toList());
    }
}
