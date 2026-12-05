package sn.jappo.notification.app;

import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.jappo.cohort.app.CohortActivityEvent;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.deliverable.app.DeliverableEvent;
import sn.jappo.meeting.app.MeetingEvent;
import sn.jappo.notification.domain.Notification;
import sn.jappo.notification.domain.NotificationPreference;
import sn.jappo.notification.domain.NotificationRepositories.NotificationRepository;
import sn.jappo.notification.domain.NotificationRepositories.PreferenceRepository;
import sn.jappo.notification.domain.NotificationType;
import sn.jappo.organization.app.InvitationAcceptedEvent;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.realtime.RealtimePublisher;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.i18n.Moment;
import sn.jappo.shared.i18n.Text;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Notifications (docs/api.md, § 7 et 8.10). Les modules publient des faits (livrable rendu,
 * invitation acceptée…) ; ce service décide qui prévenir, applique les préférences de chacun et
 * enregistre les notifications dans la même transaction que l'action. Une fois la transaction
 * validée, la cloche des destinataires est prévenue en temps réel ; les emails partent par la
 * file d'envoi (NotificationMailer).
 */
@Service
public class NotificationService {

    /** Délai avant l'email d'un type groupé : les messages arrivés entre-temps partent ensemble. */
    public static final Duration GROUPING_DELAY = Duration.ofMinutes(10);
    private static final int EXCERPT = 180;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Notification prête à afficher. */
    public record View(Notification notification, Map<String, Object> payload) {
    }

    public record Page(List<View> items, long unreadCount, boolean hasMore) {
    }

    public record Preference(NotificationType type, boolean inApp, boolean email) {
    }

    private final NotificationRepository notifications;
    private final PreferenceRepository preferences;
    private final MemberRepository members;
    private final CohortRepository cohorts;
    private final People people;
    private final RealtimePublisher realtime;
    private final Clock clock;

    public NotificationService(NotificationRepository notifications, PreferenceRepository preferences, MemberRepository members,
                               CohortRepository cohorts, People people, RealtimePublisher realtime, Clock clock) {
        this.notifications = notifications;
        this.preferences = preferences;
        this.members = members;
        this.cohorts = cohorts;
        this.people = people;
        this.realtime = realtime;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ événements

    @EventListener
    public void on(DeliverableEvent e) {
        Object actor = name(e.actorMemberId());
        String activity = e.activityTitle();
        NotificationType type;
        Text title;
        Set<UUID> recipients = new HashSet<>();
        switch (e.kind()) {
            case SUBMITTED -> {
                type = NotificationType.DELIVERABLE_SUBMITTED;
                title = e.versionNumber() != null && e.versionNumber() > 1
                        ? Text.of("notify.deliverable.submittedVersion", "project", e.projectName(), "activity", activity, "version", e.versionNumber())
                        : Text.of("notify.deliverable.submitted", "project", e.projectName(), "activity", activity);
                recipients.addAll(e.facilitatorIds());
                // Sans coach, ce sont les admins qui relisent.
                if (recipients.isEmpty()) members.findAllByRoleAndRemovedAtIsNull(MemberRole.ADMIN).forEach(m -> recipients.add(m.getId()));
            }
            case CHANGES_REQUESTED -> {
                type = NotificationType.DELIVERABLE_CHANGES_REQUESTED;
                title = Text.of("notify.deliverable.changesRequested", "actor", actor, "activity", activity);
                recipients.addAll(e.holderIds());
            }
            case APPROVED -> {
                type = NotificationType.DELIVERABLE_APPROVED;
                title = Text.of("notify.deliverable.approved", "actor", actor, "activity", activity);
                recipients.addAll(e.holderIds());
            }
            case REOPENED -> {
                type = NotificationType.DELIVERABLE_REOPENED;
                title = Text.of("notify.deliverable.reopened", "actor", actor, "activity", activity);
                recipients.addAll(e.holderIds());
            }
            default -> {
                type = NotificationType.DELIVERABLE_COMMENT;
                title = Text.of("notify.deliverable.comment", "actor", actor, "activity", activity);
                recipients.addAll(e.holderIds());
                recipients.addAll(e.facilitatorIds());
                recipients.addAll(e.threadMemberIds());
            }
        }
        recipients.remove(e.actorMemberId());
        String excerpt = excerpt(e.excerpt());
        Object text = excerpt;
        if (e.correctionDueDate() != null) {
            Moment due = Moment.of(e.correctionDueDate(), "short");
            text = excerpt == null ? Text.of("notify.deliverable.correctionDue", "date", due)
                    : Text.of("notify.deliverable.excerptCorrectionDue", "excerpt", excerpt, "date", due);
        }
        Object shown = text;
        notify(e.organizationId(), recipients, type, memberId -> {
            boolean holder = e.holderIds().contains(memberId);
            Map<String, Object> query = new LinkedHashMap<>();
            String path;
            if (holder) {
                path = "parcours";
            } else {
                path = "programmes/" + e.programId() + "/cohortes/" + e.cohortId();
                if (e.kind() == DeliverableEvent.Kind.SUBMITTED) query.put("vue", "relire");
            }
            query.put("participation", e.enrollmentId().toString());
            query.put("livrable", e.activityId().toString());
            return payload(title, shown, actor, e.projectName(), path, query,
                    Map.of("enrollmentId", e.enrollmentId().toString(), "activityId", e.activityId().toString()));
        });
    }

    @EventListener
    public void on(CohortActivityEvent e) {
        Object actor = name(e.actorMemberId());
        Text title = Text.of("notify.activity.added", "actor", actor, "activity", e.activityTitle());
        Text text = e.projectName() == null ? null : Text.of("notify.activity.forProject", "project", e.projectName());
        Set<UUID> recipients = new HashSet<>(e.holderIds());
        recipients.remove(e.actorMemberId());
        notify(e.organizationId(), recipients, NotificationType.ACTIVITY_ADDED,
                memberId -> payload(title, text, actor, e.projectName(), "parcours", Map.of(),
                        Map.of("activityId", e.activityId().toString())));
    }

    @EventListener
    public void on(InvitationAcceptedEvent e) {
        String who = (e.firstName() + " " + e.lastName()).strip();
        String path = e.cohortId() == null ? "parametres"
                : cohorts.findById(e.cohortId()).map(c -> "programmes/" + c.getProgramId() + "/cohortes/" + c.getId()).orElse("accueil");
        if (e.projectId() != null) {
            notify(e.organizationId(), Set.of(e.invitedByMemberId()), NotificationType.INVITATION_ACCEPTED,
                    memberId -> payload(Text.of("notify.invitation.joinedProject", "name", who), Text.of("notify.invitation.sharedProject"),
                            who, null, "parcours", Map.of("fiche", e.projectId().toString()), Map.of()));
            return;
        }
        Text text = Text.of("notify.invitation.acceptedAs", "role", e.role().label());
        notify(e.organizationId(), Set.of(e.invitedByMemberId()), NotificationType.INVITATION_ACCEPTED,
                memberId -> payload(Text.of("notify.invitation.joinedOrganization", "name", who), text, who, null,
                        path, Map.of(), Map.of()));
    }

    @EventListener
    public void on(MeetingEvent e) {
        Object actor = name(e.actorMemberId());
        Text where = e.online() ? Text.of("notify.meeting.online") : Text.of("notify.meeting.at", "location", e.location());
        NotificationType type;
        Text title;
        switch (e.kind()) {
            case SCHEDULED -> {
                type = NotificationType.MEETING_SCHEDULED;
                title = Text.of("notify.meeting.scheduled", "actor", actor, "title", e.title());
            }
            case UPDATED -> {
                type = NotificationType.MEETING_UPDATED;
                title = Text.of("notify.meeting.updated", "title", e.title());
            }
            default -> {
                type = NotificationType.MEETING_CANCELLED;
                title = Text.of("notify.meeting.cancelled", "actor", actor, "title", e.title());
            }
        }
        // La date d'abord : c'est ce qu'on cherche en lisant
        Text text = Text.of("notify.meeting.summary", "when", e.when(), "where", where);
        notify(e.organizationId(), e.recipientIds(), type, memberId -> payload(title, text, actor, null,
                e.entrepreneurIds().contains(memberId) ? "parcours" : "accueil",
                Map.of("seance", e.meetingId().toString()), Map.of("meetingId", e.meetingId().toString())));
    }

    // ------------------------------------------------------------------ cloche

    @Transactional(readOnly = true)
    public Page list(CurrentMember current, boolean unreadOnly, Instant before, int limit) {
        int size = Math.clamp(limit, 1, 50);
        List<Notification> found = unreadOnly
                ? notifications.findAllByRecipientMemberIdAndReadAtIsNullOrderByCreatedAtDesc(current.memberId(), Limit.of(size + 1))
                : before == null
                ? notifications.findAllByRecipientMemberIdOrderByCreatedAtDesc(current.memberId(), Limit.of(size + 1))
                : notifications.findAllByRecipientMemberIdAndCreatedAtBeforeOrderByCreatedAtDesc(current.memberId(), before, Limit.of(size + 1));
        boolean more = found.size() > size;
        List<View> views = found.stream().limit(size).map(n -> new View(n, localized(read(n.getPayload()), Languages.current()))).toList();
        return new Page(views, notifications.countByRecipientMemberIdAndReadAtIsNull(current.memberId()), more);
    }

    @Transactional(readOnly = true)
    public long unreadCount(CurrentMember current) {
        return notifications.countByRecipientMemberIdAndReadAtIsNull(current.memberId());
    }

    @Transactional
    public void markRead(CurrentMember current, UUID id) {
        Notification n = notifications.findById(id).filter(x -> x.getRecipientMemberId().equals(current.memberId()))
                .orElseThrow(ApiException::notFound);
        n.markRead(clock.instant());
    }

    @Transactional
    public void markAllRead(CurrentMember current) {
        notifications.markAllRead(current.memberId(), clock.instant());
    }

    // ------------------------------------------------------------------ préférences (propres au compte)

    @Transactional(readOnly = true)
    public List<Preference> preferences(UUID userId) {
        Map<String, NotificationPreference> saved = preferences.findAllByUserId(userId).stream()
                .collect(Collectors.toMap(NotificationPreference::getType, Function.identity()));
        List<Preference> result = new ArrayList<>();
        for (NotificationType t : NotificationType.values()) {
            NotificationPreference p = saved.get(t.code());
            result.add(p == null ? new Preference(t, true, t.emailByDefault()) : new Preference(t, p.isInApp(), p.isEmail()));
        }
        return result;
    }

    @Transactional
    public List<Preference> updatePreferences(UUID userId, Collection<Preference> changes) {
        Map<String, NotificationPreference> saved = preferences.findAllByUserId(userId).stream()
                .collect(Collectors.toMap(NotificationPreference::getType, Function.identity()));
        for (Preference change : changes) {
            NotificationPreference p = saved.get(change.type().code());
            if (p == null) preferences.save(new NotificationPreference(userId, change.type(), change.inApp(), change.email()));
            else p.update(change.inApp(), change.email());
        }
        preferences.flush();
        return preferences(userId);
    }

    // ------------------------------------------------------------------ interne

    /**
     * Crée une notification par destinataire actif, selon ses préférences. Les cloches sont
     * prévenues après validation de la transaction (jamais pour une action annulée).
     */
    private void notify(UUID organizationId, Set<UUID> recipientIds, NotificationType type, Function<UUID, Map<String, Object>> payloadFor) {
        if (recipientIds.isEmpty()) return;
        List<Member> recipients = members.findAllById(recipientIds).stream().filter(Member::isActive).toList();
        if (recipients.isEmpty()) return;
        Map<UUID, NotificationPreference> prefs = preferences.findAllByUserIdInAndType(recipients.stream().map(Member::getUserId).toList(), type.code())
                .stream().collect(Collectors.toMap(NotificationPreference::getUserId, Function.identity()));
        Instant now = clock.instant();
        List<UUID> ring = new ArrayList<>();
        for (Member m : recipients) {
            NotificationPreference p = prefs.get(m.getUserId());
            boolean inApp = p == null || p.isInApp();
            boolean email = p == null ? type.emailByDefault() : p.isEmail();
            if (!inApp && !email) continue;
            Instant due = null;
            if (email) {
                due = type.grouped()
                        ? notifications.findFirstByRecipientMemberIdAndTypeAndEmailedAtIsNullAndEmailDueAtAfterOrderByEmailDueAt(m.getId(), type.code(), now)
                                .map(Notification::getEmailDueAt).orElse(now.plus(GROUPING_DELAY))
                        : now;
            }
            notifications.save(new Notification(m.getId(), type, JSON.writeValueAsString(payloadFor.apply(m.getId())), inApp ? null : now, due));
            if (inApp) ring.add(m.getUserId());
        }
        if (ring.isEmpty()) return;
        Runnable push = () -> realtime.publish(ring, organizationId, "notification.created", Map.of("type", type.code()));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    push.run();
                }
            });
        } else {
            push.run();
        }
    }

    /** Titre et extrait sont rangés comme textes à traduire ({@link Text#toMap()}) : chacun les lit dans sa langue. */
    private static Map<String, Object> payload(Text title, Object excerpt, Object actor, String project, String path,
                                               Map<String, Object> query, Map<String, Object> subject) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("title", title.toMap());
        if (excerpt instanceof Text t) p.put("excerpt", t.toMap());
        else if (excerpt instanceof String s && !s.isBlank()) p.put("excerpt", s);
        if (actor instanceof String name) p.put("actor", name);
        if (project != null) p.put("project", project);
        p.put("link", Map.of("path", path, "query", query));
        if (!subject.isEmpty()) p.put("subject", subject);
        return p;
    }

    /**
     * Contenu prêt à lire dans une langue : titre et extrait rédigés. Les anciennes notifications,
     * rangées déjà rédigées en français, restent lisibles telles quelles. Un extrait rédigé par JAPPO
     * (pas une citation) commence par une majuscule, même s'il s'ouvre sur une date.
     */
    static Map<String, Object> localized(Map<String, Object> payload, String language) {
        Map<String, Object> p = new LinkedHashMap<>(payload);
        p.put("title", Text.render(payload.get("title"), language));
        Object excerpt = payload.get("excerpt");
        if (excerpt != null) {
            String text = Text.render(excerpt, language);
            p.put("excerpt", excerpt instanceof Map<?, ?> ? capitalize(text) : text);
        }
        return p;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> read(String payload) {
        return JSON.readValue(payload, Map.class);
    }

    /** Nom de la personne, ou « Quelqu'un » (à traduire) si elle est introuvable. */
    private Object name(UUID memberId) {
        People.Person p = people.of(Set.of(memberId)).get(memberId);
        return p == null ? Text.of("notify.someone") : (p.firstName() + " " + p.lastName()).strip();
    }

    private static String capitalize(String text) {
        return text == null || text.isEmpty() ? "" : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static String excerpt(String text) {
        if (text == null || text.isBlank()) return null;
        String one = text.strip().replaceAll("\\s+", " ");
        return one.length() <= EXCERPT ? one : one.substring(0, EXCERPT - 1).strip() + "…";
    }
}
