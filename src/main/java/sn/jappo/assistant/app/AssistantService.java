package sn.jappo.assistant.app;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.assistant.domain.AiConversation;
import sn.jappo.assistant.domain.AiMessage;
import sn.jappo.assistant.domain.AiPendingAction;
import sn.jappo.assistant.domain.AssistantRepositories.ConversationRepository;
import sn.jappo.assistant.domain.AssistantRepositories.MessageRepository;
import sn.jappo.assistant.domain.AssistantRepositories.PendingActionRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.tenant.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Languages;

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
    public record Prepared(CurrentMember current, UUID conversationId, String title, String label, List<LlmClient.Message> messages,
                           double temperature, boolean agent, String language) {
        public UUID organizationId() {
            return current.organizationId();
        }
    }

    /** Une action proposée, telle que l'écran la montre (avec son résultat une fois traitée). */
    public record ActionView(UUID id, String type, String title, List<String> lines, AiPendingAction.Status status, Instant expiresAt,
                             String result, String link, String error) {
    }

    /** Un message et les actions qu'il propose. */
    public record MessageView(AiMessage message, List<ActionView> actions) {
    }

    private static final int HISTORY = 16;
    /** Tours de l'agent pour une question : de quoi proposer plusieurs actions et les corriger. */
    private static final int ROUNDS = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final PendingActionRepository pendingActions;
    private final AssistantContext context;
    private final AgentActions actions;
    private final LlmClient llm;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public AssistantService(ConversationRepository conversations, MessageRepository messages, PendingActionRepository pendingActions,
                            AssistantContext context, AgentActions actions, LlmClient llm, RateLimiter rateLimiter,
                            PlatformTransactionManager transactionManager, Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.pendingActions = pendingActions;
        this.context = context;
        this.actions = actions;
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
    public List<MessageView> messages(CurrentMember current, UUID conversationId) {
        List<AiMessage> list = messages.findAllByConversationIdOrderByCreatedAt(mine(current, conversationId).getId());
        Map<UUID, List<ActionView>> byMessage = new HashMap<>();
        for (AiPendingAction a : pendingActions.findAllByMessageIdInOrderByCreatedAt(list.stream().map(AiMessage::getId).toList())) {
            byMessage.computeIfAbsent(a.getMessageId(), k -> new ArrayList<>()).add(view(a));
        }
        return list.stream().map(m -> new MessageView(m, byMessage.getOrDefault(m.getId(), List.of()))).toList();
    }

    @Transactional
    public void delete(CurrentMember current, UUID conversationId) {
        AiConversation conversation = mine(current, conversationId);
        List<AiMessage> list = messages.findAllByConversationIdOrderByCreatedAt(conversation.getId());
        pendingActions.deleteAll(pendingActions.findAllByMessageIdInOrderByCreatedAt(list.stream().map(AiMessage::getId).toList()));
        messages.deleteAll(list);
        conversations.delete(conversation);
    }

    // ------------------------------------------------------------------ actions proposées

    /** Confirmer : l'action s'exécute avec les droits normaux de la personne. Échec : expliqué, rien n'est fait. */
    public ActionView confirm(CurrentMember current, UUID actionId) {
        AiPendingAction found = transaction.execute(status -> ownAction(current, actionId));
        if (!found.isOpen(clock.instant())) {
            throw ApiException.conflict("ACTION_CLOSED", found.getStatus() == AiPendingAction.Status.PENDING
                    ? "error.assistant.expired" : "error.assistant.handled");
        }
        ObjectNode payload = (ObjectNode) JSON.readTree(found.getPayload());
        try {
            return transaction.execute(status -> {
                AgentActions.Result result = actions.execute(current, found.getType(), payload.path("args"));
                payload.put("result", result.summary());
                if (result.link() != null) payload.put("link", result.link());
                AiPendingAction action = pendingActions.findById(actionId).orElseThrow(ApiException::notFound);
                action.confirmed(current.memberId(), clock.instant(), JSON.writeValueAsString(payload));
                pendingActions.flush();
                return view(action);
            });
        } catch (ApiException | AgentActions.Invalid e) {
            return transaction.execute(status -> {
                AiPendingAction action = pendingActions.findById(actionId).orElseThrow(ApiException::notFound);
                action.failed(current.memberId(), clock.instant(), e instanceof ApiException api ? api.message(Languages.current()) : e.getMessage());
                return view(action);
            });
        }
    }

    @Transactional
    public ActionView reject(CurrentMember current, UUID actionId) {
        AiPendingAction action = ownAction(current, actionId);
        if (action.getStatus() != AiPendingAction.Status.PENDING) throw ApiException.conflict("ACTION_CLOSED", "error.assistant.handled");
        action.rejected(current.memberId(), clock.instant());
        return view(action);
    }

    private AiPendingAction ownAction(CurrentMember current, UUID actionId) {
        AiPendingAction action = pendingActions.findById(actionId).orElseThrow(ApiException::notFound);
        AiMessage message = messages.findById(action.getMessageId()).orElseThrow(ApiException::notFound);
        mine(current, message.getConversationId());
        return action;
    }

    private static ActionView view(AiPendingAction a) {
        JsonNode p = JSON.readTree(a.getPayload());
        List<String> lines = new ArrayList<>();
        p.path("lines").forEach(l -> lines.add(l.asString()));
        return new ActionView(a.getId(), a.getType(), p.path("title").asString(""), lines, a.getStatus(), a.getExpiresAt(),
                p.path("result").isString() ? p.path("result").asString() : null, p.path("link").isString() ? p.path("link").asString() : null,
                a.getErrorMessage());
    }

    // ------------------------------------------------------------------ répondre

    /** Dans la requête : droits, contexte, conversation (créée au premier message), question enregistrée. */
    @Transactional
    public Prepared prepare(CurrentMember current, Ask ask) {
        String question = ask.message() == null ? "" : ask.message().strip();
        if (question.isEmpty()) throw ApiException.invalid("message", "NOT_BLANK", "error.assistant.question");
        Mode mode = ask.mode() == null ? Mode.CHAT : ask.mode();
        boolean entrepreneur = current.is(MemberRole.PARTICIPANT);
        if (entrepreneur && (mode == Mode.FEEDBACK || mode == Mode.SESSION)) {
            throw ApiException.forbidden("error.assistant.staffOnly");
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

        String language = Languages.current();
        // Agent (actions proposées) pour les questions libres ; les aides ciblées répondent seulement
        boolean agent = mode == Mode.CHAT;
        List<LlmClient.Message> prompt = new ArrayList<>();
        prompt.add(new LlmClient.Message("system", (entrepreneur ? TUTOR : TEAM) + (agent ? (entrepreneur ? AGENT_TUTOR : AGENT_TEAM) : "")
                + modeHint(mode) + language(language) + "\n\n==================== CONTEXTE JAPPO ====================\n" + built.text()));
        for (AiMessage m : history.subList(Math.max(0, history.size() - HISTORY), history.size())) {
            if (m.getContent().isBlank()) continue;
            prompt.add(new LlmClient.Message(m.getRole() == AiMessage.Role.USER ? "user" : "assistant", m.getContent()));
        }
        prompt.add(new LlmClient.Message("user", question));
        return new Prepared(current, conversation.getId(), conversation.getTitle(), built.label(), prompt,
                mode == Mode.FEEDBACK || mode == Mode.SUMMARY || agent ? 0.3 : 0.6, agent, language);
    }

    /**
     * Hors de la requête (flux continu) : le texte arrive morceau par morceau. En mode agent, le modèle
     * peut appeler des outils : chaque appel est vérifié et devient une action proposée (montrée par
     * {@code onAction}, à confirmer) ; le modèle en reçoit le résultat et peut en proposer d'autres.
     */
    public UUID answer(Prepared prepared, Consumer<String> onDelta, Consumer<ActionView> onAction) {
        UUID messageId = inTenant(prepared, () -> messages.save(new AiMessage(prepared.conversationId(), AiMessage.Role.ASSISTANT, "",
                llm.model())).getId());
        List<LlmClient.Message> conversation = new ArrayList<>(prepared.messages());
        List<ObjectNode> tools = prepared.agent() ? inTenant(prepared, () -> actions.tools(prepared.current())) : List.of();
        StringBuilder reply = new StringBuilder();
        Set<String> proposed = new HashSet<>();
        int count = 0;
        for (int round = 0; round < ROUNDS; round++) {
            if (round > 0 && !reply.isEmpty() && !reply.toString().endsWith("\n")) {
                reply.append("\n\n");
                onDelta.accept("\n\n");
            }
            LlmClient.Turn turn = llm.turn(conversation, tools, prepared.temperature(), delta -> {
                reply.append(delta);
                onDelta.accept(delta);
            });
            if (turn.toolCalls().isEmpty()) break;
            conversation.add(new LlmClient.Message("assistant", turn.content(), turn.toolCalls(), null));
            for (LlmClient.ToolCall call : turn.toolCalls()) {
                String outcome;
                if (!proposed.add(call.name() + call.arguments())) {
                    outcome = "{\"statut\":\"déjà proposée plus haut\"}";
                } else {
                    try {
                        ActionView view = inTenant(prepared, () -> propose(prepared.current(), messageId, call));
                        onAction.accept(view);
                        count++;
                        outcome = JSON.writeValueAsString(Map.of("statut", "proposée, en attente de confirmation par la personne",
                                "apercu", view.title()));
                    } catch (AgentActions.Invalid | ApiException e) {
                        outcome = JSON.writeValueAsString(Map.of("erreur", e.getMessage() == null ? "Action impossible" : e.getMessage()));
                    } catch (RuntimeException e) {
                        outcome = "{\"erreur\":\"paramètres illisibles : renvoyez un JSON valide\"}";
                    }
                }
                conversation.add(LlmClient.Message.tool(call.id(), outcome));
            }
        }
        if (reply.isEmpty() && count > 0) {
            String text = Messages.pluralIn(prepared.language(), "ai.proposed", count);
            reply.append(text);
            onDelta.accept(text);
        }
        String content = clean(reply.toString());
        inTenant(prepared, () -> {
            messages.findById(messageId).ifPresent(m -> m.complete(content.isEmpty() ? "…" : content));
            conversations.findById(prepared.conversationId()).ifPresent(c -> c.touch(clock.instant()));
            return null;
        });
        return messageId;
    }

    /** Sans action (compatibilité). */
    public UUID answer(Prepared prepared, Consumer<String> onDelta) {
        return answer(prepared, onDelta, action -> { });
    }

    /** Vérifier une proposition du modèle et la mettre en attente de confirmation. */
    private ActionView propose(CurrentMember current, UUID messageId, LlmClient.ToolCall call) {
        JsonNode args;
        try {
            args = JSON.readTree(call.arguments());
        } catch (RuntimeException e) {
            throw new AgentActions.Invalid("paramètres illisibles : renvoyez un JSON valide.");
        }
        AgentActions.Preview preview = actions.preview(current, call.name(), args);
        ObjectNode payload = JSON.createObjectNode();
        payload.set("args", args);
        payload.put("title", preview.title());
        preview.lines().forEach(payload.withArray("lines")::add);
        AiPendingAction action = pendingActions.save(new AiPendingAction(messageId, call.name(), JSON.writeValueAsString(payload), clock.instant()));
        pendingActions.flush();
        return view(action);
    }

    private <T> T inTenant(Prepared prepared, java.util.function.Supplier<T> work) {
        return TenantContext.callAs(prepared.organizationId(), () -> transaction.execute(status -> work.get()));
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

    /** L'agent de l'équipe : proposer des actions, toujours confirmées par la personne. */
    private static final String AGENT_TEAM = """

            AGIR : tu es aussi un agent. Quand la personne te demande de faire quelque chose dans JAPPO
            (planifier, déplacer ou annuler une séance, écrire un message, valider un livrable ou demander
            une correction, inviter un entrepreneur…), APPELLE les outils, un appel par action ; s'il y a
            plusieurs choses à faire, propose-les TOUTES. Chaque action est montrée à la personne, qui la
            confirme ou la refuse : n'écris JAMAIS « envoyé », « planifié », « fait » : écris « je propose de… ».
            - Utilise UNIQUEMENT les identifiants (id) donnés dans le contexte ; s'il en manque un (projet,
              personne, séance introuvable), demande une précision au lieu d'inventer.
            - Les identifiants servent UNIQUEMENT aux paramètres d'id des outils : ne les écris JAMAIS dans un
              texte lu par une personne (message, titre, ordre du jour) ni dans ta réponse ; nomme l'activité,
              la séance ou la personne par son nom.
            - Dates : convertis « jeudi », « demain à 10h »… en AAAA-MM-JJTHH:MM à partir de la date du jour.
            - Si un outil renvoie une erreur, corrige et repropose, ou explique le problème en une phrase.
            - Appelle l'outil DIRECTEMENT, sans demander d'abord « voulez-vous que je… ? » : la personne verra
              l'action et la confirmera ou la refusera elle-même.
            - Après tes propositions, une seule phrase courte : ce que tu proposes, à confirmer ci-dessous.
            - Vouvoie toujours la personne.
            """;

    /** L'agent de l'entrepreneur : peu d'actions, et jamais à la place de son travail. */
    private static final String AGENT_TUTOR = """

            AGIR : tu peux aussi proposer deux actions, que l'entrepreneur confirmera : écrire un message
            (à son coach en privé, ou dans le canal de son projet) et marquer comme faite une activité
            SANS livrable. Quand il te demande d'écrire ou de prévenir quelqu'un, ou de cocher une activité,
            appelle DIRECTEMENT l'outil (n'écris pas le message dans ta réponse et ne demande pas « voulez-vous
            que je l'envoie ? ») : il verra l'action et la confirmera lui-même. Utilise UNIQUEMENT les
            identifiants du contexte, et seulement dans les paramètres d'id : jamais dans le texte d'un message
            ni dans ta réponse (nomme l'activité par son nom). Ne dis jamais que c'est fait : c'est proposé, à confirmer.
            """;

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

            FORME : dans la langue indiquée plus bas (ou dans celle de l'entrepreneur s'il écrit autrement), tutoiement
            interdit : vouvoie-le. Réponses courtes et claires (souvent 5 à 12 lignes), en Markdown simple
            (paragraphes, listes, **gras**, titres ### au besoin ; pas de tableau). Cite les ressources
            jointes par leur titre quand elles aident.
            Si une échéance approche dans le contexte, tu peux le rappeler en une phrase.
            """;

    /** La langue de réponse : celle de l'interface de la personne, sauf si elle écrit dans une autre. */
    private static String language(String language) {
        return "\n\nLANGUE : réponds en " + Languages.name(language) + " (la langue de l'interface de la personne), "
                + "sauf si elle t'écrit dans une autre langue : réponds alors dans la sienne.\n";
    }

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

            FORME : dans la langue indiquée plus bas, vouvoiement, Markdown simple (paragraphes, listes, **gras**, titres ###,
            pas de tableau), réponses
            courtes sauf si on te demande un document (ordre du jour, retour détaillé).
            """;
}
