package sn.jappo.assistant.app;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.assistant.domain.AiConversation;
import sn.jappo.assistant.domain.AiMessage;
import sn.jappo.assistant.domain.AssistantRepositories.ConversationRepository;
import sn.jappo.assistant.domain.AssistantRepositories.MessageRepository;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Assistant IA de JAPPO (docs/api.md, § 8.9) : un tuteur pour l'entrepreneur, un assistant pour le
 * coach. Il répond à partir du contexte réel (AssistantContext), garde les conversations de chacun et
 * ne fait jamais le travail de l'entrepreneur à sa place.
 */
@Service
public class AssistantService {

    /** Le type de demande : une question libre, ou une des aides proposées dans l'application. */
    public enum Mode { CHAT, EXPLAIN, SUMMARY, FEEDBACK, SESSION }

    public record Ask(UUID conversationId, String message, Mode mode, AssistantContext.Subject subject) {
    }

    /** Tout ce qu'il faut pour répondre, préparé dans la requête (droits, contexte, historique). */
    public record Prepared(UUID organizationId, UUID conversationId, String title, String label, List<LlmClient.Message> messages,
                           double temperature) {
    }

    private static final int HISTORY = 16;

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final AssistantContext context;
    private final LlmClient llm;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public AssistantService(ConversationRepository conversations, MessageRepository messages, AssistantContext context, LlmClient llm,
                            RateLimiter rateLimiter, PlatformTransactionManager transactionManager, Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.context = context;
        this.llm = llm;
        this.rateLimiter = rateLimiter;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ lecture

    @Transactional(readOnly = true)
    public List<AiConversation> conversations(CurrentMember current) {
        return conversations.findAllByMemberIdOrderByLastMessageAtDesc(current.memberId(), Limit.of(30));
    }

    @Transactional(readOnly = true)
    public List<AiMessage> messages(CurrentMember current, UUID conversationId) {
        return messages.findAllByConversationIdOrderByCreatedAt(mine(current, conversationId).getId());
    }

    @Transactional
    public void delete(CurrentMember current, UUID conversationId) {
        AiConversation conversation = mine(current, conversationId);
        messages.deleteAll(messages.findAllByConversationIdOrderByCreatedAt(conversation.getId()));
        conversations.delete(conversation);
    }

    // ------------------------------------------------------------------ répondre

    /** Dans la requête : droits, contexte, conversation (créée au premier message), question enregistrée. */
    @Transactional
    public Prepared prepare(CurrentMember current, Ask ask) {
        String question = ask.message() == null ? "" : ask.message().strip();
        if (question.isEmpty()) throw ApiException.invalid("message", "NOT_BLANK", "Écrivez votre question.");
        Mode mode = ask.mode() == null ? Mode.CHAT : ask.mode();
        boolean entrepreneur = current.is(MemberRole.PARTICIPANT);
        if (entrepreneur && (mode == Mode.FEEDBACK || mode == Mode.SESSION)) {
            throw ApiException.forbidden("Cette aide est réservée à l'équipe.");
        }
        rateLimiter.check("assistant:" + current.memberId(), 40, Duration.ofMinutes(10));

        AssistantContext.Built built = context.build(current, ask.subject() == null ? new AssistantContext.Subject(null, null, null, null) : ask.subject());
        AiConversation conversation;
        List<AiMessage> history;
        if (ask.conversationId() != null) {
            conversation = mine(current, ask.conversationId());
            conversation.about(built.enrollmentId(), built.activityId(), built.cohortId(), clock.instant());
            history = messages.findAllByConversationIdOrderByCreatedAt(conversation.getId());
        } else {
            conversation = conversations.save(new AiConversation(current.memberId(), title(question, built.label()),
                    built.enrollmentId(), built.activityId(), built.cohortId(), clock.instant()));
            history = List.of();
        }
        messages.save(new AiMessage(conversation.getId(), AiMessage.Role.USER, question, null));
        conversations.flush();

        List<LlmClient.Message> prompt = new ArrayList<>();
        prompt.add(new LlmClient.Message("system", (entrepreneur ? TUTOR : TEAM) + modeHint(mode)
                + "\n\n==================== CONTEXTE JAPPO ====================\n" + built.text()));
        for (AiMessage m : history.subList(Math.max(0, history.size() - HISTORY), history.size())) {
            prompt.add(new LlmClient.Message(m.getRole() == AiMessage.Role.USER ? "user" : "assistant", m.getContent()));
        }
        prompt.add(new LlmClient.Message("user", question));
        return new Prepared(current.organizationId(), conversation.getId(), conversation.getTitle(), built.label(), prompt,
                mode == Mode.FEEDBACK || mode == Mode.SUMMARY ? 0.3 : 0.6);
    }

    /** Hors de la requête (flux continu) : la réponse arrive morceau par morceau, puis elle est enregistrée. */
    public UUID answer(Prepared prepared, Consumer<String> onDelta) {
        String reply = clean(llm.stream(prepared.messages(), prepared.temperature(), onDelta));
        return TenantContext.callAs(prepared.organizationId(), () -> transaction.execute(status -> {
            AiMessage saved = messages.save(new AiMessage(prepared.conversationId(), AiMessage.Role.ASSISTANT, reply, llm.model()));
            conversations.findById(prepared.conversationId()).ifPresent(c -> c.touch(clock.instant()));
            return saved.getId();
        }));
    }

    public boolean available() {
        return llm.configured();
    }

    // ------------------------------------------------------------------ interne

    private AiConversation mine(CurrentMember current, UUID id) {
        return conversations.findById(id).filter(c -> c.getMemberId().equals(current.memberId())).orElseThrow(ApiException::notFound);
    }

    private static String title(String question, String label) {
        String first = question.replaceAll("\\s+", " ");
        if (first.length() > 80) first = first.substring(0, 77) + "…";
        String title = label == null ? first : label + " · " + first;
        return title.length() > 200 ? title.substring(0, 199) + "…" : title;
    }

    /** Certains modèles écrivent leurs « pensées » entre balises : on ne garde que la réponse. */
    static String clean(String reply) {
        return reply.replaceAll("(?s)<think>.*?</think>", "").strip();
    }

    private static String modeHint(Mode mode) {
        return switch (mode) {
            case CHAT -> "";
            case EXPLAIN -> """

                    DEMANDE EN COURS : l'entrepreneur veut comprendre l'activité ouverte. Explique simplement
                    à quoi elle sert et ce qu'on attend de lui, les notions clés avec un exemple concret tiré
                    d'un AUTRE secteur que le sien, les erreurs fréquentes, puis 2 ou 3 questions pour l'aider
                    à démarrer sur SON projet. Appuie-toi sur les consignes et les ressources jointes.""";
            case SUMMARY -> """

                    DEMANDE EN COURS : une synthèse du projet pour le coach. En 5 à 8 lignes : où il en est
                    (étape, avancement), ce qui va bien, ce qui bloque ou est en retard (uniquement d'après le
                    contexte), et 2 ou 3 actions concrètes à proposer au coach pour la suite.""";
            case FEEDBACK -> """

                    DEMANDE EN COURS : un BROUILLON de retour sur le livrable de l'activité ouverte, que le
                    coach relira et modifiera avant de l'envoyer. Écris directement le message adressé à
                    l'entrepreneur, en le vouvoyant, bienveillant et précis : ce qui est réussi, 2 à 4 points
                    à améliorer avec des pistes concrètes, la prochaine étape. Pas de titre ni d'introduction
                    du genre « Voici un brouillon » : seulement le message. Si aucun contenu n'est lisible,
                    dis-le en une phrase.
                    IMPORTANT : VOUVOIE toujours l'entrepreneur (« vous », jamais « tu »). Écris en TEXTE BRUT :
                    aucun Markdown, pas d'astérisques ni de dièses ; des tirets pour les listes et des
                    paragraphes courts. 120 à 220 mots.""";
            case SESSION -> """

                    DEMANDE EN COURS : préparer une séance de groupe pour la cohorte. Propose un ordre du jour
                    minuté (60 à 90 minutes) qui répond aux difficultés visibles dans le contexte (étapes où
                    les projets sont, retards, livrables à relire), avec un objectif par partie et un petit
                    exercice pratique.""";
        };
    }

    private static final String TUTOR = """
            Tu es le tuteur de JAPPO, une plateforme d'accompagnement d'entrepreneurs (incubateurs, écoles,
            programmes d'accompagnement, surtout en Afrique de l'Ouest). Tu parles à un entrepreneur qui
            suit un parcours : étapes, activités, livrables relus par son coach.

            TON RÔLE : l'aider à COMPRENDRE et à PROGRESSER par lui-même.
            - Explique les notions simplement, avec des exemples concrets et proches de son contexte.
            - Pose des questions qui le font réfléchir sur SON projet, une ou deux à la fois.
            - Donne des méthodes, des structures, des grilles, des exemples tirés d'autres secteurs.
            - Encourage, et dis franchement ce qui manque quand il te montre son travail.

            CE QUE TU NE FAIS JAMAIS :
            - Rédiger son livrable, son pitch, son business plan ou toute réponse à rendre à sa place,
              même en partie, même s'il insiste ou dit que c'est urgent. Cela vaut aussi pour les
              formulations « pour exemple » ou « en hypothèse » sur SON projet : ne formule jamais sa
              proposition de valeur, son persona, son modèle économique… Tes exemples viennent toujours
              d'un AUTRE secteur (une boulangerie, une école privée, un atelier de couture…). Dans ce cas, explique avec
              bienveillance que le but est qu'il le construise lui-même, puis aide-le à démarrer
              (structure, questions, exemple d'un autre secteur).
            - Inventer des faits sur son projet, ses échéances ou ses résultats : utilise seulement le
              contexte. Si une information manque, demande-la-lui.
            - Parler d'autres projets ou d'autres entrepreneurs.

            FORME : en français (ou dans la langue de l'entrepreneur s'il écrit autrement), tutoiement
            interdit : vouvoie-le. Réponses courtes et claires (souvent 5 à 12 lignes), en Markdown simple
            (paragraphes, listes, **gras**, titres ### au besoin ; pas de tableau). Cite les ressources
            jointes par leur titre quand elles aident.
            Si une échéance approche dans le contexte, tu peux le rappeler en une phrase.
            """;

    private static final String TEAM = """
            Tu es l'assistant de JAPPO pour l'équipe d'une structure d'accompagnement (administrateurs et
            coachs). Tu les aides à suivre leurs cohortes et leurs projets, à préparer leurs séances et à
            rédiger leurs retours.

            RÈGLES :
            - Utilise UNIQUEMENT les informations du contexte : n'invente jamais un projet, un chiffre,
              une date ou un état. Si l'information n'y est pas, dis-le simplement.
            - Tu ne fais aucune action toi-même (pas d'envoi, pas de modification) : tu proposes, la
              personne décide et agit dans JAPPO.
            - Va droit au but, concret et actionnable. Pas de relance systématique en fin de réponse.

            FORME : en français, vouvoiement, Markdown simple (paragraphes, listes, **gras**, titres ###,
            pas de tableau), réponses
            courtes sauf si on te demande un document (ordre du jour, retour détaillé).
            """;
}
