package sn.jappo.meeting.app;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.cohort.app.People;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.meeting.domain.MeetingGuest;
import sn.jappo.meeting.domain.MeetingGuestRepository;
import sn.jappo.meeting.domain.MeetingRepository;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.SecureTokens;
import sn.jappo.shared.tenant.SystemScope;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Personnes extérieures à la structure dans une séance, comme sur Google Meet (docs/api.md, § 8.8).
 *
 * <ul>
 *   <li>Le lien de la séance (/r/{code}) : on donne son nom et on demande à entrer ; quelqu'un de
 *   l'équipe présent dans la salle admet ou refuse. La demande se suit avec un secret.</li>
 *   <li>Invitée par email : un lien personnel ({@code ?invite=}) qui fait entrer directement.</li>
 * </ul>
 *
 * Les routes publiques ne connaissent pas la structure : la séance se retrouve par son code (sans
 * filtre de structure), puis tout se fait dans la structure de la séance.
 */
@Service
public class MeetingGuestService {

    public static final int MAX_GUEST_EMAILS = 50;
    /** Au-delà, la salle d'attente est pleine : on ne fait plus attendre personne. */
    private static final int MAX_WAITING = 30;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMMM 'à' HH'h'mm", Locale.FRENCH);

    /** Ce qu'une personne extérieure voit d'une séance avant d'entrer. */
    public record PublicInfo(String organizationName, String organizationSlug, UUID meetingId, String title, Instant startsAt,
                             Instant endsAt, Instant joinOpensAt, Instant closesAt, Meeting.Status status, Meeting.Kind kind,
                             String hostName, boolean joinable, boolean invited) {
    }

    /** Une demande d'entrée : à suivre avec son secret (montré une seule fois). */
    public record Request(UUID requestId, String secret, MeetingGuest.Status status) {
    }

    /** Où en est la demande ; admise et salle ouverte : de quoi entrer. */
    public record Progress(String status, Instant joinOpensAt, String url, String token) {
    }

    private final MeetingRepository meetings;
    private final MeetingGuestRepository guests;
    private final OrganizationRepository organizations;
    private final People people;
    private final LiveKitTokens livekit;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final SystemScope systemScope;
    private final AppProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public MeetingGuestService(MeetingRepository meetings, MeetingGuestRepository guests, OrganizationRepository organizations,
                               People people, LiveKitTokens livekit, Mailer mailer, RateLimiter rateLimiter, SystemScope systemScope,
                               AppProperties properties, PlatformTransactionManager transactionManager, Clock clock) {
        this.meetings = meetings;
        this.guests = guests;
        this.organizations = organizations;
        this.people = people;
        this.livekit = livekit;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.systemScope = systemScope;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ public (par le lien)

    public PublicInfo info(String code, String inviteToken) {
        Meeting found = byCode(code);
        Organization organization = organizations.findById(found.getOrganizationId()).orElseThrow(ApiException::notFound);
        return inMeeting(found, meeting -> {
            People.Person host = people.of(Set.of(meeting.getHostMemberId())).get(meeting.getHostMemberId());
            boolean invited = inviteToken != null && guests.findByInviteHash(SecureTokens.hash(inviteToken))
                    .filter(g -> g.getMeetingId().equals(meeting.getId())).isPresent();
            Instant now = clock.instant();
            return new PublicInfo(organization.getName(), organization.getSlug(), meeting.getId(), meeting.getTitle(),
                    meeting.getStartsAt(), meeting.endsAt(), meeting.getStartsAt().minus(Meeting.JOIN_MARGIN), meeting.closesAt(),
                    meeting.status(now), meeting.getKind(), host == null ? null : (host.firstName() + " " + host.lastName()).strip(),
                    meeting.isJoinable(now), invited);
        });
    }

    /** Demander à entrer ; avec son lien personnel (invitation par email), on est admis d'office. */
    public Request ask(String code, String name, String inviteToken, String rateKey) {
        rateLimiter.check("meeting-guest:" + rateKey, 20, Duration.ofHours(1));
        String cleanName = name == null ? "" : name.strip();
        if (cleanName.isEmpty()) throw ApiException.invalid("name", "NOT_BLANK", "Indiquez votre nom.");
        Meeting found = byCode(code);
        return inMeeting(found, meeting -> {
            Instant now = clock.instant();
            if (!open(meeting, now)) throw ApiException.conflict("MEETING_ENDED", "Cette séance est terminée.");
            String secret = SecureTokens.generate();
            MeetingGuest guest = inviteToken == null ? null : guests.findByInviteHash(SecureTokens.hash(inviteToken))
                    .filter(g -> g.getMeetingId().equals(meeting.getId())).orElse(null);
            if (guest != null) {
                if (guest.getStatus() == MeetingGuest.Status.REFUSED) throw ApiException.forbidden("Votre invitation a été retirée.");
                guest.arrive(cleanName, SecureTokens.hash(secret), now);
            } else {
                if (guests.countByMeetingIdAndStatus(meeting.getId(), MeetingGuest.Status.WAITING) >= MAX_WAITING) {
                    throw ApiException.conflict("WAITING_ROOM_FULL", "Trop de personnes attendent déjà. Réessayez dans un instant.");
                }
                guest = MeetingGuest.waiting(meeting.getId(), cleanName, SecureTokens.hash(secret), now);
            }
            guests.saveAndFlush(guest);
            return new Request(guest.getId(), secret, guest.getStatus());
        });
    }

    /** Suivre sa demande ; admise et salle ouverte : le jeton pour entrer (la première entrée vaut présence). */
    public Progress progress(String code, UUID requestId, String secret) {
        Meeting found = byCode(code);
        return inMeeting(found, meeting -> {
            MeetingGuest guest = guests.findById(requestId)
                    .filter(g -> g.getMeetingId().equals(meeting.getId()))
                    .filter(g -> g.getSecretHash() != null && secret != null && g.getSecretHash().equals(SecureTokens.hash(secret)))
                    .orElseThrow(ApiException::notFound);
            Instant now = clock.instant();
            Instant opens = meeting.getStartsAt().minus(Meeting.JOIN_MARGIN);
            if (!open(meeting, now)) return new Progress("CLOSED", opens, null, null);
            if (guest.getStatus() != MeetingGuest.Status.ADMITTED) return new Progress(guest.getStatus().name(), opens, null, null);
            if (!meeting.isJoinable(now)) return new Progress("ADMITTED", opens, null, null);
            if (!livekit.configured()) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VIDEO_UNAVAILABLE", "La visio n'est pas encore configurée.");
            }
            guest.recordArrival(now);
            Duration validity = MeetingService.tokenValidity(meeting, now);
            LiveKitTokens.Access access = livekit.issueGuest(meeting.getRoomName(), guest.identity(), guest.getName(), now, validity);
            return new Progress("ADMITTED", opens, access.url(), access.token());
        });
    }

    // ------------------------------------------------------------------ pour l'équipe (droits vérifiés par MeetingService)

    List<MeetingGuest> of(UUID meetingId) {
        return guests.findAllByMeetingIdOrderByCreatedAt(meetingId);
    }

    List<MeetingGuest> ofAll(Collection<UUID> meetingIds) {
        return meetingIds.isEmpty() ? List.of() : guests.findAllByMeetingIdIn(meetingIds);
    }

    void decide(Meeting meeting, UUID guestId, boolean admit, UUID by) {
        MeetingGuest guest = guests.findById(guestId).filter(g -> g.getMeetingId().equals(meeting.getId())).orElseThrow(ApiException::notFound);
        if (admit) guest.admit(by, clock.instant());
        else guest.refuse(by, clock.instant());
        guests.flush();
    }

    /**
     * Invitations par email : les nouvelles adresses reçoivent leur lien personnel ; celles retirées
     * de la liste perdent leur invitation (si elles ne sont pas encore venues).
     */
    void invite(Meeting meeting, Collection<String> emails, String inviterName) {
        Set<String> wanted = new LinkedHashSet<>();
        for (String raw : emails) {
            String email = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
            if (email.isEmpty()) continue;
            if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
                throw ApiException.invalid("guestEmails", "EMAIL_INVALID", "Adresse email invalide : " + email);
            }
            wanted.add(email);
        }
        if (wanted.size() > MAX_GUEST_EMAILS) {
            throw ApiException.invalid("guestEmails", "TOO_MANY", "Au plus " + MAX_GUEST_EMAILS + " invités par email.");
        }
        List<MeetingGuest> current = of(meeting.getId());
        Set<String> known = new LinkedHashSet<>();
        for (MeetingGuest g : current) {
            if (g.getEmail() == null) continue;
            if (wanted.contains(g.getEmail())) known.add(g.getEmail());
            else if (g.getAttendedAt() == null) guests.delete(g);
        }
        Organization organization = organizations.findById(meeting.getOrganizationId()).orElseThrow(ApiException::notFound);
        List<String[]> toSend = new ArrayList<>();
        for (String email : wanted) {
            if (known.contains(email)) continue;
            String token = SecureTokens.generate();
            guests.save(MeetingGuest.invited(meeting.getId(), email, SecureTokens.hash(token)));
            toSend.add(new String[]{email, token});
        }
        guests.flush();
        for (String[] item : toSend) sendInvitation(organization, meeting, inviterName, item[0], item[1]);
    }

    private void sendInvitation(Organization organization, Meeting meeting, String inviterName, String email, String token) {
        ZoneId zone = organization.getTimezone() == null ? ZoneId.of("Africa/Dakar") : ZoneId.of(organization.getTimezone());
        String when = meeting.getKind() == Meeting.Kind.LINK ? "quand vous le souhaitez (lien valable 30 jours)"
                : WHEN.format(meeting.getStartsAt().atZone(zone)) + " (" + meeting.getDurationMinutes() + " min)";
        mailer.send(email, inviterName + " vous invite à « " + meeting.getTitle() + " »", """
                Bonjour,

                %s (%s) vous invite à une séance en visio : « %s ».
                Quand : %s.

                Pour rejoindre la séance, suivez ce lien personnel, depuis votre navigateur :
                %s/r/%s?invite=%s

                Aucun compte n'est nécessaire. Ce lien vous est réservé : ne le transférez pas.

                L'équipe JAPPO""".formatted(inviterName, organization.getName(), meeting.getTitle(), when,
                properties.frontendUrl(), meeting.getJoinCode(), token));
    }

    // ------------------------------------------------------------------ interne

    private Meeting byCode(String code) {
        String clean = code == null ? "" : code.strip().toLowerCase(Locale.ROOT);
        return systemScope.call(() -> meetings.findByJoinCode(clean))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEETING_LINK_NOT_FOUND",
                        "Ce lien de séance est introuvable. Vérifiez l'adresse reçue."));
    }

    /** Dans la structure de la séance, dans une transaction. */
    private <T> T inMeeting(Meeting found, java.util.function.Function<Meeting, T> action) {
        return TenantContext.callAs(found.getOrganizationId(), () -> transaction.execute(status ->
                action.apply(meetings.findById(found.getId()).orElseThrow(ApiException::notFound))));
    }

    /** On peut encore demander à entrer : ni annulée, ni terminée, ni fermée. */
    private static boolean open(Meeting meeting, Instant now) {
        return meeting.getCancelledAt() == null && meeting.getEndedAt() == null && now.isBefore(meeting.closesAt())
                && Objects.equals(meeting.getMode(), Meeting.Mode.ONLINE);
    }
}
