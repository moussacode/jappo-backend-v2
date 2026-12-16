package sn.jappo.coach.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.coach.domain.CoachConversation;
import sn.jappo.coach.domain.CoachConversation.Side;
import sn.jappo.coach.domain.CoachMessage;
import sn.jappo.coach.domain.ClientProfile;
import sn.jappo.coach.domain.CoachRepositories.ClientProfileRepository;
import sn.jappo.coach.domain.CoachRepositories.CoachConversationRepository;
import sn.jappo.coach.domain.CoachRepositories.CoachMessageRepository;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.read.CoachReads.ClientConversation;
import sn.jappo.coach.read.CoachReads.Person;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.mail.MailText;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Supplier;

/**
 * Échanges entre une personne inscrite et un coach indépendant (étape 45b). Sans compte, on ne peut
 * pas écrire. La conversation appartient à l'espace du coach ; la personne n'en est pas membre et
 * n'y voit que sa conversation. Les emails préviennent sans recopier le message : on répond dans
 * JAPPO. docs/api.md, § 8.21.
 */
@Service
public class CoachInquiryService {

    public static final int MAX_LENGTH = 4000;

    /** Une conversation et ses messages, du plus ancien au plus récent. */
    public record Thread<T>(T conversation, List<CoachMessage> messages) {
    }

    /** Une conversation vue du coach, avec la personne en face. */
    /** Vue du coach : la conversation, la personne et sa fiche projet (si elle l'a remplie). */
    public record CoachSide(CoachConversation conversation, Person person, ClientProfile profile) {
    }

    private final CoachConversationRepository conversations;
    private final CoachMessageRepository messages;
    private final ClientProfileRepository profiles;
    private final CoachReads reads;
    private final OrganizationService organizations;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final AppProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public CoachInquiryService(CoachConversationRepository conversations, CoachMessageRepository messages,
                               ClientProfileRepository profiles, CoachReads reads,
                               OrganizationService organizations, Mailer mailer, RateLimiter rateLimiter,
                               AppProperties properties, PlatformTransactionManager transactionManager, Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.profiles = profiles;
        this.reads = reads;
        this.organizations = organizations;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ la personne (son compte, hors espace)

    public List<ClientConversation> mine(UUID userId) {
        return reads.clientConversations(userId);
    }

    /** Écrire à un coach depuis sa page : ouvre l'échange, ou continue celui qui existe. */
    public UUID start(UUID userId, String coachSlug, String body) {
        rateLimiter.check("coach-inquiry:start:" + userId, 20, Duration.ofDays(1));
        String text = clean(body);
        UUID organizationId = reads.published(coachSlug).orElseThrow(ApiException::notFound).organizationId();
        if (reads.isMember(organizationId, userId)) throw ApiException.conflict("OWN_SPACE", "error.inquiry.ownSpace");
        UUID id = inSpace(organizationId, () -> {
            CoachConversation conversation = conversations.findByUserId(userId).orElseGet(() -> new CoachConversation(userId));
            return post(conversation, Side.CLIENT, userId, text, null);
        });
        return id;
    }

    public Thread<ClientConversation> thread(UUID userId, UUID conversationId) {
        ClientConversation ref = reads.clientConversation(userId, conversationId).orElseThrow(ApiException::notFound);
        List<CoachMessage> list = inSpace(ref.organizationId(), () -> {
            conversations.findById(conversationId).orElseThrow(ApiException::notFound).read(Side.CLIENT, clock.instant());
            return history(conversationId);
        });
        return new Thread<>(reads.clientConversation(userId, conversationId).orElse(ref), list);
    }

    public void send(UUID userId, UUID conversationId, String body) {
        send(userId, conversationId, body, null);
    }

    /** Avec la clé d'envoi du client : le même message renvoyé (file hors ligne) n'est enregistré qu'une fois. */
    public void send(UUID userId, UUID conversationId, String body, String clientKey) {
        String text = clean(body);
        String key = clientKey(clientKey);
        ClientConversation ref = reads.clientConversation(userId, conversationId).orElseThrow(ApiException::notFound);
        inSpace(ref.organizationId(), () -> post(conversations.findById(conversationId).orElseThrow(ApiException::notFound),
                Side.CLIENT, userId, text, key));
    }

    // ------------------------------------------------------------------ le coach (dans son espace)

    @Transactional(readOnly = true)
    public List<CoachSide> inbox() {
        coachSpace();
        List<CoachConversation> all = conversations.findAllByOrderByLastMessageAtDesc();
        List<UUID> userIds = all.stream().map(CoachConversation::getUserId).toList();
        Map<UUID, Person> people = reads.people(userIds);
        Map<UUID, ClientProfile> fiches = userIds.isEmpty() ? Map.of()
                : profiles.findByUserIdIn(userIds).stream().collect(Collectors.toMap(ClientProfile::getUserId, f -> f));
        return all.stream().map(c -> new CoachSide(c, people.get(c.getUserId()), fiches.get(c.getUserId()))).toList();
    }

    @Transactional(readOnly = true)
    public long unread() {
        coachSpace();
        return conversations.findAllByOrderByLastMessageAtDesc().stream().filter(c -> c.unreadFor(Side.COACH)).count();
    }

    @Transactional
    public Thread<CoachSide> coachThread(UUID conversationId) {
        coachSpace();
        CoachConversation conversation = conversations.findById(conversationId).orElseThrow(ApiException::notFound);
        conversation.read(Side.COACH, clock.instant());
        Person person = reads.people(Set.of(conversation.getUserId())).get(conversation.getUserId());
        ClientProfile fiche = profiles.findByUserId(conversation.getUserId()).orElse(null);
        return new Thread<>(new CoachSide(conversation, person, fiche), history(conversationId));
    }

    @Transactional
    public void coachSend(UUID conversationId, UUID coachUserId, String body) {
        coachSend(conversationId, coachUserId, body, null);
    }

    @Transactional
    public void coachSend(UUID conversationId, UUID coachUserId, String body, String clientKey) {
        coachSpace();
        String text = clean(body);
        String key = clientKey(clientKey);
        if (key != null && messages.existsByAuthorUserIdAndClientKey(coachUserId, key)) return;
        rateLimiter.check("coach-inquiry:reply:" + coachUserId, 300, Duration.ofHours(1));
        post(conversations.findById(conversationId).orElseThrow(ApiException::notFound), Side.COACH, coachUserId, text, key);
    }

    /** Bloquer : la personne ne peut plus écrire (elle garde l'historique). */
    @Transactional
    public CoachConversation block(UUID conversationId, boolean blocked) {
        coachSpace();
        CoachConversation conversation = conversations.findById(conversationId).orElseThrow(ApiException::notFound);
        conversation.block(blocked, clock.instant());
        return conversation;
    }

    // ------------------------------------------------------------------ interne

    /** Enregistre le message ; prévient l'autre côté par email s'il avait tout lu. */
    private UUID post(CoachConversation conversation, Side author, UUID authorId, String text, String clientKey) {
        // Déjà reçu (renvoi de la file hors ligne) : rien de plus, ni message ni email.
        if (clientKey != null && messages.existsByAuthorUserIdAndClientKey(authorId, clientKey)) return conversation.getId();
        if (author == Side.CLIENT) {
            if (conversation.isBlocked()) throw ApiException.forbidden("error.inquiry.blocked");
            rateLimiter.check("coach-inquiry:send:" + authorId, 60, Duration.ofHours(1));
        }
        boolean notify = conversation.record(author, text, clock.instant());
        conversations.saveAndFlush(conversation);
        messages.saveAndFlush(new CoachMessage(conversation.getId(), author, authorId, text).withClientKey(clientKey));
        if (notify) {
            UUID organizationId = conversation.getOrganizationId();
            UUID conversationId = conversation.getId();
            UUID clientId = conversation.getUserId();
            afterCommit(() -> {
                if (author == Side.CLIENT) notifyCoach(organizationId, clientId, conversationId);
                else notifyClient(organizationId, clientId, conversationId);
            });
        }
        return conversation.getId();
    }

    private static String clientKey(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String key = raw.strip();
        if (key.length() > 64) throw ApiException.invalid("Idempotency-Key", "SIZE", "error.deliverable.keyTooLong");
        return key;
    }

    private List<CoachMessage> history(UUID conversationId) {
        List<CoachMessage> list = new ArrayList<>(messages.findTop300ByConversationIdOrderByCreatedAtDescIdDesc(conversationId));
        Collections.reverse(list);
        return list;
    }

    private void notifyCoach(UUID organizationId, UUID clientId, UUID conversationId) {
        CoachReads.CoachContact coach = reads.coachContact(organizationId).orElse(null);
        Person client = reads.people(Set.of(clientId)).get(clientId);
        if (coach == null || client == null) return;
        String lang = Languages.orDefault(coach.locale());
        mailer.send(coach.email(), Messages.in(lang, "mail.inquiry.toCoach.subject", "name", client.fullName()),
                MailText.body(lang, coach.firstName(), "mail.inquiry.toCoach.body", "name", client.fullName(),
                        "url", properties.frontendUrl(), "slug", reads.organizationSlug(organizationId), "id", conversationId));
    }

    private void notifyClient(UUID organizationId, UUID clientId, UUID conversationId) {
        CoachReads.CoachContact coach = reads.coachContact(organizationId).orElse(null);
        Person client = reads.people(Set.of(clientId)).get(clientId);
        if (coach == null || client == null) return;
        String coachName = ((coach.firstName() == null ? "" : coach.firstName()) + " " + (coach.lastName() == null ? "" : coach.lastName())).strip();
        String lang = Languages.orDefault(client.locale());
        mailer.send(client.email(), Messages.in(lang, "mail.inquiry.toClient.subject", "name", coachName),
                MailText.body(lang, client.firstName(), "mail.inquiry.toClient.body", "name", coachName,
                        "url", properties.frontendUrl(), "id", conversationId));
    }

    private static String clean(String body) {
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) throw ApiException.invalid("body", "REQUIRED", "error.inquiry.empty");
        if (text.length() > MAX_LENGTH) throw ApiException.invalid("body", "TOO_LONG", "error.inquiry.tooLong", "max", MAX_LENGTH);
        return text;
    }

    private void coachSpace() {
        if (!organizations.current().isCoachSpace()) throw ApiException.notFound();
    }

    private <T> T inSpace(UUID organizationId, Supplier<T> work) {
        return TenantContext.callAs(organizationId, () -> transaction.execute(status -> work.get()));
    }

    private static void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }
}
