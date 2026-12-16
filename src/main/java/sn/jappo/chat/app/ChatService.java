package sn.jappo.chat.app;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.jappo.chat.domain.Channel;
import sn.jappo.chat.domain.ChatRepositories.ChannelRepository;
import sn.jappo.chat.domain.ChatRepositories.MessageRepository;
import sn.jappo.chat.domain.Message;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.realtime.RealtimePublisher;
import sn.jappo.resource.app.ResourceRef;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.resource.domain.Resource;
import sn.jappo.resource.domain.ResourceRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import sn.jappo.shared.i18n.Messages;

/**
 * Messagerie, à la manière de Slack (docs/api.md, § 8.13).
 *
 * <ul>
 *   <li>Canal de cohorte : les coachs de la cohorte et les porteurs de ses projets en cours ; canal de
 *   projet : ses porteurs et les coachs de sa cohorte. Ils se créent tout seuls.</li>
 *   <li>Canal thématique : créé par l'admin, ou par un coach pour une de ses cohortes ; pour une cohorte
 *   (même audience que son canal) ou pour toute la structure.</li>
 *   <li>Conversation privée : deux membres. Un entrepreneur écrit à l'équipe et aux entrepreneurs de
 *   ses cohortes ; l'équipe écrit à tout le monde.</li>
 *   <li>L'admin voit tous les canaux, sauf les conversations privées des autres.</li>
 * </ul>
 */
@Service
public class ChatService {

    public static final int MAX_BODY = 4000;
    private static final Instant EPOCH = Instant.EPOCH;

    /** Un canal tel que la liste le montre à une personne. */
    public record ChannelView(Channel channel, String title, String subtitle, long unread, Message last, People.Person lastAuthor,
                              People.Person other, int audience, boolean canManage) {
    }

    /** Un message prêt à afficher. */
    public record MessageView(Message message, People.Person author, MemberRole authorRole, StoredFile file, ResourceRef resource,
                              boolean mine, boolean canDelete) {
    }

    /** Une personne de l'audience d'un canal, ou à qui l'on peut écrire. */
    public record Person(People.Person person, MemberRole role, String projectName) {
    }

    private final ChannelRepository channels;
    private final MessageRepository messages;
    private final CohortRepository cohorts;
    private final EnrollmentRepository enrollments;
    private final ProjectRepository projects;
    private final MemberRepository members;
    private final People people;
    private final FileService files;
    private final ResourceRepository resources;
    private final ResourceService resourceService;
    private final RealtimePublisher realtime;
    private final Clock clock;

    public ChatService(ChannelRepository channels, MessageRepository messages, CohortRepository cohorts, EnrollmentRepository enrollments,
                       ProjectRepository projects, MemberRepository members, People people, FileService files, ResourceRepository resources,
                       ResourceService resourceService, RealtimePublisher realtime, Clock clock) {
        this.channels = channels;
        this.messages = messages;
        this.cohorts = cohorts;
        this.enrollments = enrollments;
        this.projects = projects;
        this.members = members;
        this.people = people;
        this.files = files;
        this.resources = resources;
        this.resourceService = resourceService;
        this.realtime = realtime;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ canaux

    /** Ses canaux ; ceux de ses cohortes et de ses projets se créent au passage. */
    @Transactional
    public List<ChannelView> list(CurrentMember current) {
        Set<UUID> cohortIds = myCohorts(current);
        Set<UUID> projectIds = current.is(MemberRole.ADMIN) ? Set.of() : myProjects(current, cohortIds);
        List<Channel> list = new ArrayList<>();
        list.addAll(ensure(Channel.Kind.COHORT, cohortIds));
        if (current.is(MemberRole.ADMIN)) {
            list.addAll(channels.findAll().stream().filter(c -> c.getKind() == Channel.Kind.PROJECT).toList());
        } else {
            list.addAll(ensure(Channel.Kind.PROJECT, projectIds));
        }
        for (Channel topic : channels.findAllByKindAndArchivedAtIsNull(Channel.Kind.TOPIC)) {
            if (current.is(MemberRole.ADMIN) || topic.getCohortId() == null || cohortIds.contains(topic.getCohortId())) list.add(topic);
        }
        list.addAll(channels.findDirects(current.memberId()));
        return views(current, list.stream().filter(c -> c.getArchivedAt() == null).distinct().toList());
    }

    @Transactional(readOnly = true)
    public ChannelView get(CurrentMember current, UUID channelId) {
        return views(current, List.of(accessible(current, channelId))).getFirst();
    }

    /** Qui lit ce canal. */
    @Transactional(readOnly = true)
    public List<Person> audience(CurrentMember current, UUID channelId) {
        return persons(audienceOf(accessible(current, channelId)));
    }

    /** Canal thématique : l'admin, pour une cohorte ou toute la structure ; un coach, pour une de ses cohortes. */
    @Transactional
    public ChannelView createTopic(CurrentMember current, String name, String description, UUID cohortId) {
        if (name == null || name.isBlank()) throw ApiException.invalid("name", "REQUIRED", "error.chat.name");
        if (cohortId != null) {
            Cohort cohort = cohorts.findById(cohortId).orElseThrow(ApiException::notFound);
            if (!current.is(MemberRole.ADMIN) && !cohort.hasFacilitator(current.memberId())) throw ApiException.notFound();
        } else if (!current.is(MemberRole.ADMIN)) {
            throw ApiException.invalid("cohortId", "COHORT_REQUIRED", "error.chat.cohort");
        }
        Channel channel = channels.saveAndFlush(Channel.topic(name.strip(), blankToNull(description), cohortId));
        publishAfterCommit(audienceOf(channel), current, "chat.channel", Map.of("channelId", channel.getId().toString()));
        return get(current, channel.getId());
    }

    /** Archiver un canal thématique : l'admin, ou le coach qui l'a créé. */
    @Transactional
    public void archive(CurrentMember current, UUID channelId) {
        Channel channel = accessible(current, channelId);
        if (!canManage(current, channel)) throw ApiException.forbidden("error.chat.archiveRights");
        channel.archive(clock.instant());
    }

    /** Conversation privée avec quelqu'un : retrouvée, ou créée. */
    @Transactional
    public ChannelView direct(CurrentMember current, UUID otherMemberId) {
        if (otherMemberId.equals(current.memberId())) throw ApiException.invalid("memberId", "SELF", "error.chat.self");
        if (contacts(current).stream().noneMatch(p -> p.person().memberId().equals(otherMemberId))) throw ApiException.notFound();
        Channel channel = channels.findDirect(current.memberId(), otherMemberId)
                .orElseGet(() -> channels.saveAndFlush(Channel.direct(current.memberId(), otherMemberId, current.organizationId())));
        return get(current, channel.getId());
    }

    /** À qui l'on peut écrire : l'équipe écrit à tout le monde ; un entrepreneur, à l'équipe et aux entrepreneurs de ses cohortes. */
    @Transactional(readOnly = true)
    public List<Person> contacts(CurrentMember current) {
        Set<UUID> ids = new HashSet<>();
        Stream.of(MemberRole.ADMIN, MemberRole.FACILITATOR).forEach(r -> members.findAllByRoleAndRemovedAtIsNull(r).forEach(m -> ids.add(m.getId())));
        if (current.is(MemberRole.PARTICIPANT)) {
            Set<UUID> cohortIds = myCohorts(current);
            if (!cohortIds.isEmpty()) ids.addAll(holdersIn(cohortIds));
        } else {
            members.findAllByRoleAndRemovedAtIsNull(MemberRole.PARTICIPANT).forEach(m -> ids.add(m.getId()));
        }
        ids.remove(current.memberId());
        return persons(ids);
    }

    @Transactional
    public void markRead(CurrentMember current, UUID channelId) {
        accessible(current, channelId).markRead(current.memberId(), current.organizationId(), clock.instant());
    }

    // ------------------------------------------------------------------ messages

    /** Page de messages : avant `before` (en remontant), ou après `after` (les nouveaux) ; dans l'ordre chronologique. */
    @Transactional(readOnly = true)
    public List<MessageView> messages(CurrentMember current, UUID channelId, Instant before, Instant after, int limit) {
        Channel channel = accessible(current, channelId);
        List<Message> page;
        if (after != null) {
            page = messages.findAllByChannelIdAndCreatedAtBeforeOrderByCreatedAtDesc(channel.getId(), clock.instant().plusSeconds(60), Limit.of(500))
                    .stream().filter(m -> m.getCreatedAt().isAfter(after) || (m.getEditedAt() != null && m.getEditedAt().isAfter(after))
                            || (m.getDeletedAt() != null && m.getDeletedAt().isAfter(after)))
                    .toList();
        } else {
            page = messages.findAllByChannelIdAndCreatedAtBeforeOrderByCreatedAtDesc(channel.getId(),
                    before == null ? clock.instant().plusSeconds(60) : before, Limit.of(limit));
        }
        List<Message> ordered = new ArrayList<>(page);
        ordered.sort(Comparator.comparing(Message::getCreatedAt));
        return messageViews(current, ordered);
    }

    @Transactional(readOnly = true)
    public List<MessageView> shared(CurrentMember current, UUID channelId) {
        Channel channel = accessible(current, channelId);
        return messageViews(current, messages.findShared(channel.getId(), Limit.of(200)));
    }

    @Transactional
    public MessageView post(CurrentMember current, UUID channelId, String body, UUID fileId, UUID resourceId) {
        return post(current, channelId, body, fileId, resourceId, null);
    }

    /**
     * Même chose avec une clé d'envoi (en-tête Idempotency-Key) : un message écrit hors ligne part au
     * retour du réseau, parfois deux fois ; la même clé renvoie le message déjà créé.
     */
    @Transactional
    public MessageView post(CurrentMember current, UUID channelId, String body, UUID fileId, UUID resourceId, String clientKey) {
        String key = clientKey == null || clientKey.isBlank() ? null : clientKey.strip();
        if (key != null && key.length() > 64) throw ApiException.invalid("Idempotency-Key", "SIZE", "error.deliverable.keyTooLong");
        if (key != null) {
            Message known = messages.findByAuthorMemberIdAndClientKey(current.memberId(), key).orElse(null);
            if (known != null) {
                accessible(current, known.getChannelId());
                return messageViews(current, List.of(known)).getFirst();
            }
        }
        Channel channel = accessible(current, channelId);
        if (channel.getArchivedAt() != null) throw ApiException.conflict("CHANNEL_ARCHIVED", "error.chat.archived");
        String text = blankToNull(body);
        if (text == null && fileId == null && resourceId == null) throw ApiException.invalid("body", "EMPTY", "error.chat.empty");
        if (text != null && text.length() > MAX_BODY) throw ApiException.invalid("body", "TOO_LONG", "error.chat.tooLong", "max", MAX_BODY);
        if (fileId != null) files.claim(current, fileId);
        if (resourceId != null) checkShareable(current, resourceId);
        Instant now = clock.instant();
        Message message = messages.saveAndFlush(new Message(channel.getId(), current.memberId(), text, fileId, resourceId).withClientKey(key));
        channel.touched(now);
        channel.markRead(current.memberId(), current.organizationId(), now);
        publishAfterCommit(audienceOf(channel), current, "chat.message",
                Map.of("channelId", channel.getId().toString(), "messageId", message.getId().toString()));
        return messageViews(current, List.of(message)).getFirst();
    }

    @Transactional
    public MessageView edit(CurrentMember current, UUID messageId, String body) {
        Message message = messages.findById(messageId).orElseThrow(ApiException::notFound);
        Channel channel = accessible(current, message.getChannelId());
        if (!message.getAuthorMemberId().equals(current.memberId()) || message.isDeleted()) {
            throw ApiException.forbidden("error.chat.editRights");
        }
        String text = blankToNull(body);
        if (text == null && message.getFileId() == null && message.getResourceId() == null) throw ApiException.invalid("body", "EMPTY", "error.chat.empty");
        if (text != null && text.length() > MAX_BODY) throw ApiException.invalid("body", "TOO_LONG", "error.chat.tooLong", "max", MAX_BODY);
        message.edit(text, clock.instant());
        messages.flush();
        publishAfterCommit(audienceOf(channel), current, "chat.message.updated",
                Map.of("channelId", channel.getId().toString(), "messageId", message.getId().toString()));
        return messageViews(current, List.of(message)).getFirst();
    }

    /** Son auteur, ou l'admin (modération). Le message reste à sa place : « Message supprimé ». */
    @Transactional
    public void delete(CurrentMember current, UUID messageId) {
        Message message = messages.findById(messageId).orElseThrow(ApiException::notFound);
        Channel channel = accessible(current, message.getChannelId());
        if (!message.getAuthorMemberId().equals(current.memberId()) && !current.is(MemberRole.ADMIN)) {
            throw ApiException.forbidden("error.chat.deleteRights");
        }
        if (message.isDeleted()) return;
        message.delete(clock.instant());
        messages.flush();
        publishAfterCommit(audienceOf(channel), current, "chat.message.updated",
                Map.of("channelId", channel.getId().toString(), "messageId", message.getId().toString()));
    }

    /** Fichier joint à un message, ou fichier de la ressource partagée : pour l'audience du canal. */
    @Transactional(readOnly = true)
    public FileService.Download file(CurrentMember current, UUID messageId) {
        Message message = messages.findById(messageId).orElseThrow(ApiException::notFound);
        accessible(current, message.getChannelId());
        UUID fileId = message.getFileId();
        if (fileId == null && message.getResourceId() != null) {
            fileId = resources.findById(message.getResourceId()).map(Resource::getFileId).orElse(null);
        }
        if (fileId == null) throw ApiException.notFound();
        return files.open(files.get(fileId));
    }

    // ------------------------------------------------------------------ interne : audiences

    private Channel accessible(CurrentMember current, UUID channelId) {
        Channel channel = channels.findById(channelId).orElseThrow(ApiException::notFound);
        if (!audienceOf(channel).contains(current.memberId())) throw ApiException.notFound();
        return channel;
    }

    private boolean canManage(CurrentMember current, Channel channel) {
        return channel.getKind() == Channel.Kind.TOPIC
                && (current.is(MemberRole.ADMIN) || current.userId().equals(channel.getCreatedBy()));
    }

    /** Qui lit le canal (l'admin lit tous les canaux, sauf les conversations privées des autres). */
    private Set<UUID> audienceOf(Channel channel) {
        Set<UUID> ids = new HashSet<>();
        switch (channel.getKind()) {
            case DIRECT -> {
                return channel.participantIds();
            }
            case COHORT -> ids.addAll(cohortAudience(channel.getCohortId()));
            case PROJECT -> {
                Project project = projects.findById(channel.getProjectId()).orElse(null);
                if (project != null) {
                    ids.addAll(project.holderIds());
                    enrollments.findAllByProjectIdInOrderByStartedAt(List.of(project.getId())).stream().filter(Enrollment::isActive)
                            .forEach(e -> cohorts.findById(e.getCohortId()).ifPresent(c -> ids.addAll(c.facilitatorIds())));
                }
            }
            case TOPIC -> {
                if (channel.getCohortId() != null) ids.addAll(cohortAudience(channel.getCohortId()));
                else Stream.of(MemberRole.values()).forEach(r -> members.findAllByRoleAndRemovedAtIsNull(r).forEach(m -> ids.add(m.getId())));
            }
        }
        members.findAllByRoleAndRemovedAtIsNull(MemberRole.ADMIN).forEach(m -> ids.add(m.getId()));
        return ids;
    }

    private Set<UUID> cohortAudience(UUID cohortId) {
        Set<UUID> ids = new HashSet<>();
        cohorts.findById(cohortId).ifPresent(c -> ids.addAll(c.facilitatorIds()));
        ids.addAll(holdersIn(Set.of(cohortId)));
        return ids;
    }

    /** Porteurs des projets en cours dans ces cohortes. */
    private Set<UUID> holdersIn(Collection<UUID> cohortIds) {
        List<UUID> projectIds = enrollments.findAllByCohortIdIn(cohortIds).stream().filter(Enrollment::isActive).map(Enrollment::getProjectId).toList();
        return projects.findAllById(projectIds).stream().flatMap(p -> p.holderIds().stream()).collect(Collectors.toSet());
    }

    /** Ses cohortes ouvertes : toutes pour l'admin ; celles qu'il anime ; celles de ses projets en cours. */
    private Set<UUID> myCohorts(CurrentMember current) {
        if (current.is(MemberRole.ADMIN)) {
            return cohorts.findAll().stream().filter(c -> !c.isClosed()).map(Cohort::getId).collect(Collectors.toSet());
        }
        if (current.is(MemberRole.FACILITATOR)) {
            return cohorts.findAllByFacilitator(current.memberId()).stream().filter(c -> !c.isClosed()).map(Cohort::getId).collect(Collectors.toSet());
        }
        List<UUID> mine = projects.findAllByHolder(current.memberId()).stream().map(Project::getId).toList();
        if (mine.isEmpty()) return Set.of();
        return enrollments.findAllByProjectIdInOrderByStartedAt(mine).stream().filter(Enrollment::isActive).map(Enrollment::getCohortId)
                .collect(Collectors.toSet());
    }

    /** Projets dont on lit le canal : les siens ; pour un coach, ceux en cours dans ses cohortes. */
    private Set<UUID> myProjects(CurrentMember current, Set<UUID> cohortIds) {
        if (current.is(MemberRole.PARTICIPANT)) {
            return projects.findAllByHolder(current.memberId()).stream().map(Project::getId).collect(Collectors.toSet());
        }
        if (cohortIds.isEmpty()) return Set.of();
        return enrollments.findAllByCohortIdIn(cohortIds).stream().filter(Enrollment::isActive).map(Enrollment::getProjectId).collect(Collectors.toSet());
    }

    /** Canaux automatiques (cohorte, projet) : ceux qui manquent sont créés. */
    private List<Channel> ensure(Channel.Kind kind, Set<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        List<Channel> found = new ArrayList<>(kind == Channel.Kind.COHORT
                ? channels.findAllByKindAndCohortIdIn(kind, ids) : channels.findAllByKindAndProjectIdIn(kind, ids));
        Set<UUID> have = found.stream().map(c -> kind == Channel.Kind.COHORT ? c.getCohortId() : c.getProjectId()).collect(Collectors.toSet());
        for (UUID id : ids) {
            if (have.contains(id)) continue;
            found.add(channels.save(kind == Channel.Kind.COHORT ? Channel.ofCohort(id) : Channel.ofProject(id)));
        }
        channels.flush();
        return found;
    }

    private void checkShareable(CurrentMember current, UUID resourceId) {
        if (!resourceService.visibleTo(current, resourceId)) {
            throw ApiException.invalid("resourceId", "UNKNOWN_RESOURCE", "error.resource.missing");
        }
    }

    // ------------------------------------------------------------------ interne : vues

    private List<ChannelView> views(CurrentMember current, List<Channel> list) {
        if (list.isEmpty()) return List.of();
        Set<UUID> ids = list.stream().map(Channel::getId).collect(Collectors.toSet());
        Map<UUID, Long> unread = new HashMap<>();
        for (Object[] row : messages.unread(ids, current.memberId(), EPOCH)) unread.put((UUID) row[0], (Long) row[1]);
        Map<UUID, Message> last = messages.lastOf(ids).stream().collect(Collectors.toMap(Message::getChannelId, Function.identity(), (a, b) -> a));
        Map<UUID, Cohort> cohortsById = cohorts.findAllById(list.stream().map(Channel::getCohortId).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Cohort::getId, Function.identity()));
        Map<UUID, Project> projectsById = projects.findAllById(list.stream().map(Channel::getProjectId).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Project::getId, Function.identity()));
        Set<UUID> personIds = new HashSet<>();
        list.forEach(c -> personIds.addAll(c.participantIds()));
        last.values().forEach(m -> personIds.add(m.getAuthorMemberId()));
        Map<UUID, People.Person> names = people.of(personIds);
        Map<UUID, MemberRole> roles = members.findAllById(personIds).stream().collect(Collectors.toMap(Member::getId, Member::getRole));

        List<ChannelView> views = new ArrayList<>();
        for (Channel c : list) {
            String title;
            String subtitle;
            People.Person other = null;
            switch (c.getKind()) {
                case COHORT -> {
                    Cohort cohort = cohortsById.get(c.getCohortId());
                    title = cohort == null ? Messages.t("messaging.channel.cohort") : cohort.getName();
                    subtitle = Messages.t("messaging.channel.cohortAudience");
                }
                case PROJECT -> {
                    Project project = projectsById.get(c.getProjectId());
                    title = project == null ? Messages.t("messaging.channel.project") : project.getName();
                    subtitle = Messages.t("messaging.channel.projectAudience");
                }
                case TOPIC -> {
                    title = c.getName();
                    Cohort cohort = c.getCohortId() == null ? null : cohortsById.get(c.getCohortId());
                    subtitle = c.getDescription() != null ? c.getDescription() : cohort != null ? cohort.getName() : Messages.t("messaging.channel.organizationAudience");
                }
                default -> {
                    UUID otherId = c.participantIds().stream().filter(id -> !id.equals(current.memberId())).findFirst().orElse(current.memberId());
                    other = names.get(otherId);
                    title = other == null ? "Ancien membre" : (other.firstName() + " " + other.lastName()).strip();
                    MemberRole role = roles.get(otherId);
                    subtitle = role == MemberRole.ADMIN ? "Admin" : role == MemberRole.FACILITATOR ? "Coach" : "Entrepreneur";
                }
            }
            Message m = last.get(c.getId());
            views.add(new ChannelView(c, title, subtitle, unread.getOrDefault(c.getId(), 0L), m, m == null ? null : names.get(m.getAuthorMemberId()),
                    other, c.getKind() == Channel.Kind.DIRECT ? 2 : 0, canManage(current, c)));
        }
        return views;
    }

    private List<MessageView> messageViews(CurrentMember current, List<Message> list) {
        if (list.isEmpty()) return List.of();
        Set<UUID> authors = list.stream().map(Message::getAuthorMemberId).collect(Collectors.toSet());
        Map<UUID, People.Person> names = people.of(authors);
        Map<UUID, MemberRole> roles = members.findAllById(authors).stream().collect(Collectors.toMap(Member::getId, Member::getRole));
        Map<UUID, StoredFile> filesById = new HashMap<>();
        list.stream().map(Message::getFileId).filter(Objects::nonNull).distinct().forEach(id -> filesById.put(id, files.get(id)));
        Map<UUID, ResourceRef> refs = resourceService.refs(list.stream().map(Message::getResourceId).filter(Objects::nonNull).collect(Collectors.toSet()));
        return list.stream().map(m -> new MessageView(m, names.get(m.getAuthorMemberId()), roles.get(m.getAuthorMemberId()),
                        m.getFileId() == null ? null : filesById.get(m.getFileId()), m.getResourceId() == null ? null : refs.get(m.getResourceId()),
                        m.getAuthorMemberId().equals(current.memberId()),
                        !m.isDeleted() && (m.getAuthorMemberId().equals(current.memberId()) || current.is(MemberRole.ADMIN))))
                .toList();
    }

    private List<Person> persons(Collection<UUID> ids) {
        Map<UUID, Member> byId = members.findAllById(ids).stream().filter(Member::isActive).collect(Collectors.toMap(Member::getId, Function.identity()));
        Map<UUID, People.Person> names = people.of(byId.keySet());
        Map<UUID, String> projectOf = new LinkedHashMap<>();
        for (Project p : projects.findAll()) p.holderIds().forEach(h -> projectOf.putIfAbsent(h, p.getName()));
        return byId.values().stream()
                .filter(m -> names.containsKey(m.getId()))
                .map(m -> new Person(names.get(m.getId()), m.getRole(), m.getRole() == MemberRole.PARTICIPANT ? projectOf.get(m.getId()) : null))
                .sorted(Comparator.comparing((Person p) -> p.role() == MemberRole.PARTICIPANT)
                        .thenComparing(p -> p.person().firstName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(p -> p.person().lastName(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** Prévient l'audience en temps réel, une fois la transaction validée (jamais pour une action annulée). */
    private void publishAfterCommit(Set<UUID> memberIds, CurrentMember current, String type, Map<String, Object> data) {
        List<UUID> userIds = members.findAllById(memberIds).stream().filter(Member::isActive).map(Member::getUserId).toList();
        if (userIds.isEmpty()) return;
        Runnable push = () -> realtime.publish(userIds, current.organizationId(), type, data);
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

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
