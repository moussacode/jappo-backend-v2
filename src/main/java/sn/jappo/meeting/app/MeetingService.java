package sn.jappo.meeting.app;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.app.CohortPolicy;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.meeting.domain.MeetingGuest;
import sn.jappo.meeting.domain.MeetingRepository;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Séances (docs/produit.md, § 6.11 ; docs/api.md, § 8.8).
 *
 * <ul>
 *   <li>Voir : l'admin voit tout ; un coach, les séances de ses cohortes et celles où il est invité ;
 *   un entrepreneur, celles où il est invité. Les autres n'existent pas pour lui (404).</li>
 *   <li>Planifier : l'admin ; un coach, dans ses cohortes (ou sans cohorte, entre membres de l'équipe).</li>
 *   <li>Modifier, annuler, compte rendu, présence : l'admin et l'animateur.</li>
 *   <li>Entrer dans la salle : l'animateur, les participants et l'admin, 15 minutes avant le début
 *   et jusqu'à 3 heures après la fin prévue (la séance peut déborder), sauf si l'animateur l'a terminée.</li>
 *   <li>Personnes extérieures (MeetingGuestService) : l'animateur, ou quelqu'un de l'équipe invité,
 *   les admet ; l'animateur les invite par email.</li>
 * </ul>
 */
@Service
public class MeetingService {

    public static final int MAX_PARTICIPANTS = 100;
    /** Les séances durent au plus 8 heures : borne pour retrouver celles qui sont en cours. */
    private static final Duration LONGEST = Duration.ofMinutes(480);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMMM 'à' HH'h'mm", Locale.FRENCH);

    /** Ce qu'il faut pour planifier ou modifier une séance. */
    public record Plan(String title, String description, Instant startsAt, int durationMinutes, Meeting.Mode mode, String location,
                       Meeting.Audience audience) {
    }

    /** Rattachement facultatif : une cohorte, un projet (sa participation), une activité de type séance. */
    public record Link(UUID cohortId, UUID enrollmentId, UUID cohortActivityId) {
    }

    /** Une personne proposée comme participant (avec son projet pour un entrepreneur). */
    public record Candidate(People.Person person, MemberRole role, String projectName) {
    }

    /** Une séance prête à afficher pour une personne. */
    public record View(Meeting meeting, List<Meeting.Participant> attendees, Map<UUID, People.Person> people, Map<UUID, MemberRole> roles, Cohort cohort,
                       Program program, String projectName, String activityTitle, boolean canManage, boolean canJoin,
                       boolean canEnter, boolean canAdmit, List<MeetingGuest> guests, Instant now) {
    }

    private final MeetingRepository meetings;
    private final CohortRepository cohorts;
    private final EnrollmentRepository enrollments;
    private final ProjectRepository projects;
    private final CohortActivityRepository cohortActivities;
    private final ProgramRepository programs;
    private final MemberRepository members;
    private final CohortPolicy cohortPolicy;
    private final People people;
    private final LiveKitTokens livekit;
    private final ApplicationEventPublisher events;
    private final CohortService cohortService;
    private final MeetingGuestService guestService;
    private final Clock clock;

    public MeetingService(MeetingRepository meetings, CohortRepository cohorts, EnrollmentRepository enrollments,
                          ProjectRepository projects, CohortActivityRepository cohortActivities, ProgramRepository programs,
                          MemberRepository members, CohortPolicy cohortPolicy, People people, LiveKitTokens livekit,
                          ApplicationEventPublisher events, CohortService cohortService, MeetingGuestService guestService,
                          Clock clock) {
        this.meetings = meetings;
        this.cohorts = cohorts;
        this.enrollments = enrollments;
        this.projects = projects;
        this.cohortActivities = cohortActivities;
        this.programs = programs;
        this.members = members;
        this.cohortPolicy = cohortPolicy;
        this.people = people;
        this.livekit = livekit;
        this.events = events;
        this.cohortService = cohortService;
        this.guestService = guestService;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ lecture

    /**
     * Séances qui ne sont pas terminées avant {@code from} et commencent avant {@code to}. Un coach
     * qui filtre sur une de ses cohortes (ou un de ses projets) les voit toutes, même sans y être invité.
     */
    @Transactional(readOnly = true)
    public List<View> list(CurrentMember current, Instant fromOrNull, Instant toOrNull, UUID cohortId, UUID enrollmentId) {
        Instant from = fromOrNull == null ? clock.instant() : fromOrNull;
        Instant to = toOrNull == null ? from.plus(Duration.ofDays(366)) : toOrNull;
        boolean all = current.is(MemberRole.ADMIN);
        if (!all && current.is(MemberRole.FACILITATOR)) {
            UUID scope = cohortId;
            if (scope == null && enrollmentId != null) scope = enrollments.findById(enrollmentId).map(Enrollment::getCohortId).orElse(null);
            all = scope != null && cohorts.findById(scope).map(c -> cohortPolicy.canSee(current, c)).orElse(false);
        }
        Map<UUID, Meeting> found = new LinkedHashMap<>();
        meetings.search(all, current.memberId(), from.minus(LONGEST), to, cohortId, enrollmentId).forEach(m -> found.put(m.getId(), m));
        if (!all) {
            Scope scope = scopeOf(current);
            if (!scope.cohortIds().isEmpty() || !scope.enrollmentIds().isEmpty()) {
                meetings.openTo(orNone(scope.cohortIds()), orNone(scope.enrollmentIds()), from.minus(LONGEST), to).stream()
                        .filter(m -> cohortId == null || cohortId.equals(m.getCohortId()))
                        .filter(m -> enrollmentId == null || enrollmentId.equals(m.getEnrollmentId()))
                        .forEach(m -> found.put(m.getId(), m));
            }
        }
        return views(current, found.values().stream()
                .filter(m -> m.getKind() != Meeting.Kind.LINK)
                .filter(m -> m.endsAt().isAfter(from))
                .sorted(Comparator.comparing(Meeting::getStartsAt))
                .toList());
    }

    @Transactional(readOnly = true)
    public View get(CurrentMember current, UUID id) {
        return views(current, List.of(visible(current, id))).getFirst();
    }

    /**
     * Personnes que l'on peut inviter : l'équipe (admins et coachs), plus les porteurs des projets
     * en cours de la cohorte (ou du seul projet choisi).
     */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(CurrentMember current, UUID cohortId, UUID enrollmentId) {
        Link link = resolve(current, new Link(cohortId, enrollmentId, null));
        Map<UUID, String> projectOf = new HashMap<>();
        if (link.cohortId() != null) {
            List<Enrollment> scope = link.enrollmentId() != null
                    ? List.of(enrollments.findById(link.enrollmentId()).orElseThrow(ApiException::notFound))
                    : enrollments.findAllByCohortIdOrderByStartedAt(link.cohortId()).stream().filter(Enrollment::isActive).toList();
            Map<UUID, Project> byId = projects.findAllById(scope.stream().map(Enrollment::getProjectId).toList()).stream()
                    .collect(Collectors.toMap(Project::getId, Function.identity()));
            for (Enrollment e : scope) {
                Project p = byId.get(e.getProjectId());
                if (p != null) p.holderIds().forEach(h -> projectOf.putIfAbsent(h, p.getName()));
            }
        }
        List<Member> staff = Stream.of(MemberRole.ADMIN, MemberRole.FACILITATOR)
                .flatMap(r -> members.findAllByRoleAndRemovedAtIsNull(r).stream()).toList();
        Map<UUID, Member> byId = new LinkedHashMap<>();
        staff.forEach(m -> byId.put(m.getId(), m));
        members.findAllById(projectOf.keySet()).stream().filter(Member::isActive).forEach(m -> byId.putIfAbsent(m.getId(), m));
        byId.remove(current.memberId());
        Map<UUID, People.Person> names = people.of(byId.keySet());
        return byId.values().stream()
                .filter(m -> names.containsKey(m.getId()))
                .map(m -> new Candidate(names.get(m.getId()), m.getRole(), projectOf.get(m.getId())))
                // Les entrepreneurs d'abord (le plus souvent invités), puis par prénom
                .sorted(Comparator.comparing((Candidate c) -> c.role() != MemberRole.PARTICIPANT)
                        .thenComparing(c -> c.person().firstName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(c -> c.person().lastName(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    // ------------------------------------------------------------------ écriture

    @Transactional
    public View create(CurrentMember current, Plan plan, Link requested, Set<UUID> participantIds) {
        return create(current, plan, Meeting.Kind.SCHEDULED, requested, participantIds, List.of());
    }

    /**
     * Planifier ; ou « Démarrer maintenant » (commence tout de suite, en visio) ; ou créer un lien pour
     * plus tard (sans horaire, valable 30 jours, hors agenda). Les invités sont prévenus, sauf pour un
     * lien pour plus tard (on le partage soi-même) ; les adresses email reçoivent leur lien.
     */
    @Transactional
    public View create(CurrentMember current, Plan plan, Meeting.Kind kind, Link requested, Set<UUID> participantIds,
                       Collection<String> guestEmails) {
        Link link = resolve(current, requested);
        Meeting meeting = new Meeting(current.memberId(), link.cohortId(), link.enrollmentId(), link.cohortActivityId());
        Meeting.Kind effective = kind == null ? Meeting.Kind.SCHEDULED : kind;
        meeting.kind(effective);
        Plan applied = effective == Meeting.Kind.SCHEDULED ? plan
                : new Plan(plan.title(), plan.description(), clock.instant(), plan.durationMinutes(), Meeting.Mode.ONLINE, null, plan.audience());
        apply(meeting, applied);
        meeting.replaceParticipants(checkParticipants(current, link, participantIds), current.organizationId());
        meetings.saveAndFlush(meeting);
        if (guestEmails != null && !guestEmails.isEmpty()) guestService.invite(meeting, guestEmails, nameOf(current.memberId()));
        // Un lien pour plus tard ne prévient personne : on le partage soi-même
        if (effective != Meeting.Kind.LINK) publish(MeetingEvent.Kind.SCHEDULED, current, meeting, audienceOf(meeting));
        return get(current, meeting.getId());
    }

    /** Terminer la séance pour tout le monde : la salle se ferme, plus personne n'y entre. */
    @Transactional
    public View end(CurrentMember current, UUID id) {
        Meeting meeting = manageable(current, id);
        if (meeting.getMode() != Meeting.Mode.ONLINE) throw ApiException.conflict("MEETING_IN_PERSON", "Cette séance a lieu en présentiel.");
        if (meeting.getCancelledAt() != null) throw ApiException.conflict("MEETING_CANCELLED", "Cette séance est annulée.");
        meeting.end(clock.instant());
        meetings.flush();
        livekit.closeRoom(meeting.getRoomName());
        return get(current, id);
    }

    /** Les personnes extérieures d'une séance (invitées par email, en attente, admises). */
    @Transactional(readOnly = true)
    public List<MeetingGuest> guests(CurrentMember current, UUID id) {
        Meeting meeting = visible(current, id);
        if (!canAdmit(current, meeting, audienceOf(meeting))) throw ApiException.forbidden("Seuls l'animateur et l'équipe invitée font entrer.");
        return guestService.of(meeting.getId());
    }

    /** Admettre ou refuser une personne qui attend à la porte. */
    @Transactional
    public List<MeetingGuest> decide(CurrentMember current, UUID id, UUID guestId, boolean admit) {
        Meeting meeting = visible(current, id);
        if (!canAdmit(current, meeting, audienceOf(meeting))) throw ApiException.forbidden("Seuls l'animateur et l'équipe invitée font entrer.");
        guestService.decide(meeting, guestId, admit, current.memberId());
        return guestService.of(meeting.getId());
    }

    /** Remplacer la liste des invités par email : les nouvelles adresses reçoivent leur lien personnel. */
    @Transactional
    public View inviteGuests(CurrentMember current, UUID id, Collection<String> emails) {
        Meeting meeting = manageable(current, id);
        if (meeting.getMode() != Meeting.Mode.ONLINE) throw ApiException.conflict("MEETING_IN_PERSON", "Cette séance a lieu en présentiel.");
        guestService.invite(meeting, emails, nameOf(current.memberId()));
        return get(current, id);
    }

    @Transactional
    public View update(CurrentMember current, UUID id, Plan plan) {
        Meeting meeting = manageable(current, id);
        if (meeting.getCancelledAt() != null) throw ApiException.conflict("MEETING_CANCELLED", "Cette séance est annulée.");
        boolean moved = !meeting.getStartsAt().equals(plan.startsAt()) || meeting.getDurationMinutes() != plan.durationMinutes()
                || meeting.getMode() != plan.mode() || !Objects.equals(meeting.getLocation(), blankToNull(plan.location()));
        boolean wasOver = meeting.status(clock.instant()) == Meeting.Status.ENDED;
        apply(meeting, plan);
        meetings.flush();
        // Prévenir seulement d'un changement utile : horaire, durée ou lieu d'une séance à venir
        if (moved && !wasOver) publish(MeetingEvent.Kind.UPDATED, current, meeting, audienceOf(meeting));
        return get(current, id);
    }

    @Transactional
    public View replaceParticipants(CurrentMember current, UUID id, Set<UUID> participantIds) {
        Meeting meeting = manageable(current, id);
        Link link = new Link(meeting.getCohortId(), meeting.getEnrollmentId(), meeting.getCohortActivityId());
        Set<UUID> before = meeting.participantIds();
        meeting.replaceParticipants(checkParticipants(current, link, participantIds), current.organizationId());
        meetings.flush();
        Set<UUID> added = new HashSet<>(meeting.participantIds());
        added.removeAll(before);
        if (meeting.status(clock.instant()) == Meeting.Status.UPCOMING) publish(MeetingEvent.Kind.SCHEDULED, current, meeting, added);
        return get(current, id);
    }

    @Transactional
    public View writeSummary(CurrentMember current, UUID id, String summary) {
        Meeting meeting = manageable(current, id);
        meeting.writeSummary(blankToNull(summary));
        meetings.flush();
        return get(current, id);
    }

    @Transactional
    public View markAttendance(CurrentMember current, UUID id, UUID memberId, boolean present) {
        Meeting meeting = manageable(current, id);
        if (memberId.equals(meeting.getHostMemberId()) || !audienceOf(meeting).contains(memberId)) throw ApiException.notFound();
        if (present && meeting.getStartsAt().isAfter(clock.instant())) {
            throw ApiException.conflict("MEETING_NOT_STARTED", "La présence se note une fois la séance commencée.");
        }
        meeting.recordAttendance(memberId, current.organizationId(), present ? clock.instant() : null);
        meetings.flush();
        return get(current, id);
    }

    @Transactional
    public View cancel(CurrentMember current, UUID id) {
        Meeting meeting = manageable(current, id);
        if (meeting.getCancelledAt() != null) return get(current, id);
        if (meeting.status(clock.instant()) == Meeting.Status.ENDED) {
            throw ApiException.conflict("MEETING_ENDED", "Une séance terminée ne s'annule plus.");
        }
        meeting.cancel(clock.instant());
        meetings.flush();
        publish(MeetingEvent.Kind.CANCELLED, current, meeting, audienceOf(meeting));
        return get(current, id);
    }

    /** Jeton d'entrée dans la salle ; la première entrée d'un participant vaut présence. */
    @Transactional
    public LiveKitTokens.Access join(CurrentMember current, UUID id) {
        Meeting meeting = visible(current, id);
        if (!current.is(MemberRole.ADMIN) && !involves(current, meeting)) {
            throw ApiException.forbidden("Seuls les participants entrent dans la salle.");
        }
        Instant now = clock.instant();
        if (meeting.getMode() != Meeting.Mode.ONLINE) throw ApiException.conflict("MEETING_IN_PERSON", "Cette séance a lieu en présentiel.");
        if (meeting.getCancelledAt() != null) throw ApiException.conflict("MEETING_CANCELLED", "Cette séance est annulée.");
        if (meeting.getEndedAt() != null) throw ApiException.conflict("MEETING_ENDED", "L'animateur a terminé cette séance.");
        if (now.isBefore(meeting.getStartsAt().minus(Meeting.JOIN_MARGIN))) {
            throw ApiException.conflict("MEETING_NOT_OPEN", "La salle ouvre 15 minutes avant le début de la séance.");
        }
        if (!meeting.isJoinable(now)) throw ApiException.conflict("MEETING_ENDED", "Cette séance est terminée.");
        if (!livekit.configured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VIDEO_UNAVAILABLE", "La visio n'est pas encore configurée pour cette structure.");
        }
        meeting.recordArrival(current.memberId(), current.organizationId(), now);
        return livekit.issue(meeting.getRoomName(), current.memberId(), nameOf(current.memberId()),
                meeting.getHostMemberId().equals(current.memberId()), now, tokenValidity(meeting, now));
    }

    /** Jusqu'à la fermeture de la salle (plus une marge), au plus 12 heures : au-delà, on redemande un jeton. */
    static Duration tokenValidity(Meeting meeting, Instant now) {
        Duration untilClose = Duration.between(now, meeting.closesAt()).plusHours(1);
        return untilClose.compareTo(Duration.ofHours(12)) > 0 ? Duration.ofHours(12) : untilClose;
    }

    private String nameOf(UUID memberId) {
        People.Person me = people.of(Set.of(memberId)).get(memberId);
        return me == null ? "Participant" : (me.firstName() + " " + me.lastName()).strip();
    }

    /** Faire entrer les personnes extérieures : l'animateur, l'admin, ou un coach attendu à la séance. */
    private static boolean canAdmit(CurrentMember current, Meeting meeting, Set<UUID> audience) {
        return canManage(current, meeting)
                || (current.is(MemberRole.FACILITATOR) && audience.contains(current.memberId()));
    }

    // ------------------------------------------------------------------ interne

    private void apply(Meeting meeting, Plan plan) {
        String location = blankToNull(plan.location());
        if (plan.mode() == Meeting.Mode.IN_PERSON && location == null) {
            throw ApiException.invalid("location", "LOCATION_REQUIRED", "Indiquez le lieu de la séance.");
        }
        if (plan.startsAt() == null) throw ApiException.invalid("startsAt", "NOT_NULL", "Choisissez la date et l'heure.");
        meeting.plan(plan.title().strip(), blankToNull(plan.description()), plan.startsAt(), plan.durationMinutes(), plan.mode(), location);
        Meeting.Audience audience = plan.audience() == null ? meeting.getAudience() : plan.audience();
        if (audience == Meeting.Audience.COHORT && meeting.getCohortId() == null) {
            throw ApiException.invalid("audience", "COHORT_REQUIRED", "Choisissez la cohorte invitée.");
        }
        if (audience == Meeting.Audience.PROJECT && meeting.getEnrollmentId() == null) {
            throw ApiException.invalid("audience", "PROJECT_REQUIRED", "Choisissez le projet invité.");
        }
        meeting.openTo(audience);
    }

    /** Ses cohortes et ses participations en cours : pour les séances ouvertes à toute une cohorte ou un projet. */
    private record Scope(Set<UUID> cohortIds, Set<UUID> enrollmentIds) {
    }

    private Scope scopeOf(CurrentMember current) {
        if (current.is(MemberRole.FACILITATOR)) {
            Set<UUID> cohortIds = cohorts.findAllByFacilitator(current.memberId()).stream().map(Cohort::getId).collect(Collectors.toSet());
            Set<UUID> enrollmentIds = cohortIds.isEmpty() ? Set.of() : enrollments.findAllByCohortIdIn(cohortIds).stream()
                    .map(Enrollment::getId).collect(Collectors.toSet());
            return new Scope(cohortIds, enrollmentIds);
        }
        List<UUID> mine = projects.findAllByHolder(current.memberId()).stream().map(Project::getId).toList();
        if (mine.isEmpty()) return new Scope(Set.of(), Set.of());
        List<Enrollment> active = enrollments.findAllByProjectIdInOrderByStartedAt(mine).stream().filter(Enrollment::isActive).toList();
        return new Scope(active.stream().map(Enrollment::getCohortId).collect(Collectors.toSet()),
                active.stream().map(Enrollment::getId).collect(Collectors.toSet()));
    }

    private static Set<UUID> orNone(Set<UUID> ids) {
        return ids.isEmpty() ? Set.of(new UUID(0, 0)) : ids;
    }

    /**
     * Qui est attendu : l'animateur et les invités nommés ; pour une séance de cohorte, ses coachs et
     * les porteurs de ses projets en cours ; pour une séance de projet, ses porteurs et ses coachs.
     */
    private Set<UUID> audienceOf(Meeting meeting) {
        Set<UUID> ids = new HashSet<>(meeting.participantIds());
        ids.add(meeting.getHostMemberId());
        if (meeting.getAudience() == Meeting.Audience.COHORT && meeting.getCohortId() != null) {
            cohorts.findById(meeting.getCohortId()).ifPresent(c -> ids.addAll(c.facilitatorIds()));
            List<UUID> projectIds = enrollments.findAllByCohortIdOrderByStartedAt(meeting.getCohortId()).stream()
                    .filter(Enrollment::isActive).map(Enrollment::getProjectId).toList();
            projects.findAllById(projectIds).forEach(p -> ids.addAll(p.holderIds()));
        } else if (meeting.getAudience() == Meeting.Audience.PROJECT && meeting.getEnrollmentId() != null) {
            enrollments.findById(meeting.getEnrollmentId()).ifPresent(e -> {
                projects.findById(e.getProjectId()).ifPresent(p -> ids.addAll(p.holderIds()));
                cohorts.findById(e.getCohortId()).ifPresent(c -> ids.addAll(c.facilitatorIds()));
            });
        }
        return ids;
    }

    private boolean involves(CurrentMember current, Meeting meeting) {
        return audienceOf(meeting).contains(current.memberId());
    }

    private Meeting visible(CurrentMember current, UUID id) {
        Meeting meeting = meetings.findById(id).orElseThrow(ApiException::notFound);
        if (current.is(MemberRole.ADMIN) || involves(current, meeting)) return meeting;
        if (current.is(MemberRole.FACILITATOR) && meeting.getCohortId() != null
                && cohorts.findById(meeting.getCohortId()).map(c -> cohortPolicy.canSee(current, c)).orElse(false)) {
            return meeting;
        }
        throw ApiException.notFound();
    }

    private Meeting manageable(CurrentMember current, UUID id) {
        Meeting meeting = visible(current, id);
        if (!canManage(current, meeting)) throw ApiException.forbidden("Seuls l'animateur et l'admin modifient cette séance.");
        return meeting;
    }

    private static boolean canManage(CurrentMember current, Meeting meeting) {
        return current.is(MemberRole.ADMIN) || meeting.getHostMemberId().equals(current.memberId());
    }

    /**
     * Vérifie le rattachement et le complète : la participation donne sa cohorte, l'activité doit
     * être une séance ou un atelier de cette cohorte (et du projet, si elle lui est propre).
     */
    private Link resolve(CurrentMember current, Link link) {
        UUID cohortId = link.cohortId();
        if (link.enrollmentId() != null) {
            Enrollment e = enrollments.findById(link.enrollmentId()).orElseThrow(ApiException::notFound);
            if (cohortId != null && !cohortId.equals(e.getCohortId())) {
                throw ApiException.invalid("enrollmentId", "LINK_MISMATCH", "Ce projet ne fait pas partie de cette cohorte.");
            }
            cohortId = e.getCohortId();
        }
        if (link.cohortActivityId() != null) {
            CohortActivity a = cohortActivities.findById(link.cohortActivityId()).filter(CohortActivity::isLive).orElseThrow(ApiException::notFound);
            if (cohortId != null && !cohortId.equals(a.getCohortId())) {
                throw ApiException.invalid("cohortActivityId", "LINK_MISMATCH", "Cette activité n'appartient pas à cette cohorte.");
            }
            if (a.getKind() != Activity.Kind.SESSION && a.getKind() != Activity.Kind.WORKSHOP) {
                throw ApiException.invalid("cohortActivityId", "NOT_A_SESSION", "Seules les séances et les ateliers se planifient.");
            }
            if (a.getEnrollmentId() != null && link.enrollmentId() != null && !a.getEnrollmentId().equals(link.enrollmentId())) {
                throw ApiException.invalid("cohortActivityId", "LINK_MISMATCH", "Cette activité concerne un autre projet.");
            }
            cohortId = a.getCohortId();
        }
        if (cohortId != null) {
            Cohort cohort = cohorts.findById(cohortId).orElseThrow(ApiException::notFound);
            cohortPolicy.checkCanSee(current, cohort);
        }
        return new Link(cohortId, link.enrollmentId(), link.cohortActivityId());
    }

    /**
     * Les participants sont des membres actifs. Un entrepreneur doit porter un projet en cours de
     * la cohorte de la séance (l'admin peut inviter qui il veut).
     */
    private Set<UUID> checkParticipants(CurrentMember current, Link link, Set<UUID> ids) {
        Set<UUID> wanted = new HashSet<>(ids);
        wanted.remove(current.memberId());
        if (wanted.size() > MAX_PARTICIPANTS) {
            throw ApiException.invalid("participantIds", "TOO_MANY_PARTICIPANTS", "Une séance réunit au plus " + MAX_PARTICIPANTS + " participants.");
        }
        Map<UUID, Member> found = members.findAllById(wanted).stream().filter(Member::isActive)
                .collect(Collectors.toMap(Member::getId, Function.identity()));
        if (found.size() != wanted.size()) {
            throw ApiException.invalid("participantIds", "UNKNOWN_MEMBER", "Un des participants ne fait pas partie de la structure.");
        }
        if (!current.is(MemberRole.ADMIN)) {
            Set<UUID> allowed = candidates(current, link.cohortId(), link.enrollmentId()).stream()
                    .map(c -> c.person().memberId()).collect(Collectors.toSet());
            if (!allowed.containsAll(wanted)) {
                throw ApiException.invalid("participantIds", "PARTICIPANT_OUT_OF_SCOPE",
                        "Vous ne pouvez inviter que l'équipe et les entrepreneurs de cette cohorte.");
            }
        }
        return wanted;
    }

    private void publish(MeetingEvent.Kind kind, CurrentMember current, Meeting meeting, Set<UUID> recipients) {
        Set<UUID> to = new HashSet<>(recipients);
        // L'animateur est prévenu quand quelqu'un d'autre (l'admin) change sa séance
        if (!meeting.getHostMemberId().equals(current.memberId()) && kind != MeetingEvent.Kind.SCHEDULED) to.add(meeting.getHostMemberId());
        to.remove(current.memberId());
        if (to.isEmpty()) return;
        Set<UUID> entrepreneurs = members.findAllById(to).stream().filter(m -> m.getRole() == MemberRole.PARTICIPANT)
                .map(Member::getId).collect(Collectors.toSet());
        events.publishEvent(new MeetingEvent(kind, current.organizationId(), current.memberId(), meeting.getId(), meeting.getTitle(),
                meeting.getStartsAt(), WHEN.format(meeting.getStartsAt().atZone(cohortService.zone())), meeting.getMode() == Meeting.Mode.ONLINE, meeting.getLocation(), to, entrepreneurs));
    }

    private List<View> views(CurrentMember current, List<Meeting> list) {
        if (list.isEmpty()) return List.of();
        Map<UUID, Set<UUID>> audiences = new HashMap<>();
        list.forEach(m -> audiences.put(m.getId(), audienceOf(m)));
        Set<UUID> memberIds = new HashSet<>();
        audiences.values().forEach(memberIds::addAll);
        Map<UUID, People.Person> names = people.of(memberIds);
        Map<UUID, MemberRole> roles = members.findAllById(memberIds).stream().collect(Collectors.toMap(Member::getId, Member::getRole));
        Map<UUID, Cohort> cohortsById = cohorts.findAllById(ids(list, Meeting::getCohortId)).stream()
                .collect(Collectors.toMap(Cohort::getId, Function.identity()));
        Map<UUID, Program> programsById = programs.findAllById(cohortsById.values().stream().map(Cohort::getProgramId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Program::getId, Function.identity()));
        Map<UUID, Enrollment> enrollmentsById = enrollments.findAllById(ids(list, Meeting::getEnrollmentId)).stream()
                .collect(Collectors.toMap(Enrollment::getId, Function.identity()));
        Map<UUID, Project> projectsById = projects.findAllById(enrollmentsById.values().stream().map(Enrollment::getProjectId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Project::getId, Function.identity()));
        Map<UUID, CohortActivity> activitiesById = cohortActivities.findAllById(ids(list, Meeting::getCohortActivityId)).stream()
                .collect(Collectors.toMap(CohortActivity::getId, Function.identity()));
        Instant now = clock.instant();
        // Personnes extérieures : seulement pour qui peut les faire entrer
        Set<UUID> admitting = list.stream().filter(m -> canAdmit(current, m, audiences.get(m.getId()))).map(Meeting::getId).collect(Collectors.toSet());
        Map<UUID, List<MeetingGuest>> guestsByMeeting = guestService.ofAll(admitting).stream()
                .sorted(Comparator.comparing(MeetingGuest::getCreatedAt))
                .collect(Collectors.groupingBy(MeetingGuest::getMeetingId));
        List<View> views = new ArrayList<>();
        for (Meeting m : list) {
            Cohort cohort = m.getCohortId() == null ? null : cohortsById.get(m.getCohortId());
            Enrollment enrollment = m.getEnrollmentId() == null ? null : enrollmentsById.get(m.getEnrollmentId());
            Project project = enrollment == null ? null : projectsById.get(enrollment.getProjectId());
            CohortActivity activity = m.getCohortActivityId() == null ? null : activitiesById.get(m.getCohortActivityId());
            Set<UUID> audience = audiences.get(m.getId());
            boolean canEnter = m.getMode() == Meeting.Mode.ONLINE && (current.is(MemberRole.ADMIN) || audience.contains(current.memberId()));
            boolean canJoin = canEnter && m.isJoinable(now);
            Map<UUID, Meeting.Participant> rows = m.getParticipants().stream()
                    .collect(Collectors.toMap(Meeting.Participant::memberId, Function.identity()));
            List<Meeting.Participant> attendees = audience.stream()
                    .filter(id -> !id.equals(m.getHostMemberId()))
                    .map(id -> rows.getOrDefault(id, new Meeting.Participant(id, m.getOrganizationId(), null)))
                    .toList();
            views.add(new View(m, attendees, names, roles, cohort, cohort == null ? null : programsById.get(cohort.getProgramId()),
                    project == null ? null : project.getName(), activity == null ? null : activity.getTitle(),
                    canManage(current, m), canJoin, canEnter, admitting.contains(m.getId()),
                    guestsByMeeting.getOrDefault(m.getId(), List.of()), now));
        }
        return views;
    }

    private static Set<UUID> ids(List<Meeting> list, Function<Meeting, UUID> id) {
        return list.stream().map(id).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
