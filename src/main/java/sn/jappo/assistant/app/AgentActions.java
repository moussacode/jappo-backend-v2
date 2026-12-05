package sn.jappo.assistant.app;

import org.springframework.stereotype.Component;
import sn.jappo.chat.app.ChatService;
import sn.jappo.chat.domain.Channel;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.app.Progress;
import sn.jappo.cohort.app.TrackingService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.deliverable.app.DeliverableService;
import sn.jappo.meeting.app.MeetingService;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.organization.app.InvitationService;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Moment;
import sn.jappo.shared.i18n.Languages;

/**
 * Les actions que l'agent peut proposer (outils du modèle). Chacune : sa description pour le modèle,
 * qui peut l'utiliser, la vérification et l'aperçu montré avant confirmation, puis l'exécution, avec
 * les services métier et les droits normaux de la personne. Rien ne s'exécute sans confirmation.
 */
@Component
public class AgentActions {

    /** Ce qui sera fait, tel que la personne le voit avant de confirmer. */
    public record Preview(String title, List<String> lines) {
    }

    /** Ce qui a été fait ; {@code link} : où le voir (ex. « seance:{id} », « canal:{id} »). */
    public record Result(String summary, String link) {
    }

    /** Paramètres incomplets ou faux : le modèle reçoit le message pour corriger sa proposition. */
    public static class Invalid extends RuntimeException {
        public Invalid(String message) {
            super(message);
        }
    }

    interface Action {
        String name();

        ObjectNode tool();

        boolean allowed(CurrentMember current);

        Preview preview(CurrentMember current, JsonNode args);

        Result execute(CurrentMember current, JsonNode args);
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    /** Un identifiant technique (UUID), seul ou entre parenthèses avec son libellé : « (activité 01a2…) ». */
    private static final Pattern TECHNICAL_ID = Pattern.compile(
            "\\s*\\((?:[^()]*?\\s)?[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\)"
                    + "|\\s*[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final MeetingService meetings;
    private final ChatService chat;
    private final DeliverableService deliverables;
    private final InvitationService invitations;
    private final TrackingService tracking;
    private final CohortService cohorts;
    private final People people;
    private final Clock clock;
    private final Map<String, Action> actions = new LinkedHashMap<>();

    public AgentActions(MeetingService meetings, ChatService chat, DeliverableService deliverables, InvitationService invitations,
                        TrackingService tracking, CohortService cohorts, People people, Clock clock) {
        this.clock = clock;
        this.meetings = meetings;
        this.chat = chat;
        this.deliverables = deliverables;
        this.invitations = invitations;
        this.tracking = tracking;
        this.cohorts = cohorts;
        this.people = people;
        for (Action a : List.of(new PlanMeeting(), new MoveMeeting(), new CancelMeeting(), new SendMessage(), new ReviewDeliverable(),
                new InviteEntrepreneur(), new MarkDone())) {
            actions.put(a.name(), a);
        }
    }

    /** Les outils proposés au modèle pour cette personne. */
    public List<ObjectNode> tools(CurrentMember current) {
        return actions.values().stream().filter(a -> a.allowed(current)).map(Action::tool).toList();
    }

    public Preview preview(CurrentMember current, String name, JsonNode args) {
        return find(current, name).preview(current, args);
    }

    public Result execute(CurrentMember current, String name, JsonNode args) {
        return find(current, name).execute(current, args);
    }

    private Action find(CurrentMember current, String name) {
        Action action = actions.get(name);
        if (action == null || !action.allowed(current)) throw new Invalid("Action inconnue ou non permise : " + name);
        return action;
    }

    private static boolean staff(CurrentMember current) {
        return current.is(MemberRole.ADMIN) || current.is(MemberRole.FACILITATOR);
    }

    // ================================================================== actions

    /** Planifier une séance (équipe). */
    private final class PlanMeeting implements Action {
        public String name() { return "planifier_seance"; }

        public boolean allowed(CurrentMember current) { return staff(current); }

        public ObjectNode tool() {
            ObjectNode p = params();
            prop(p, "titre", "string", "Titre court de la séance");
            prop(p, "debut", "string", "Date et heure de début, heure locale, format AAAA-MM-JJTHH:MM");
            prop(p, "duree_minutes", "integer", "Durée en minutes (15 à 480, 60 par défaut)");
            enumProp(p, "mode", "En visio ou en présentiel (en visio par défaut)", "EN_VISIO", "EN_PRESENTIEL");
            prop(p, "lieu", "string", "Lieu, obligatoire en présentiel");
            prop(p, "cohorte_id", "string", "Identifiant de la cohorte (pour une séance de cohorte)");
            prop(p, "participation_id", "string", "Identifiant de participation du projet (pour un point avec un projet)");
            enumProp(p, "invites", "Qui est invité : toute la cohorte, l'équipe du projet, ou seulement les membres choisis",
                    "COHORTE", "PROJET", "MEMBRES");
            arrayProp(p, "membres_ids", "Identifiants des membres invités (avec invites = MEMBRES)");
            prop(p, "ordre_du_jour", "string", "Ordre du jour, facultatif");
            return define(name(), "Planifier une séance (visio ou présentiel) avec une cohorte, un projet ou des membres de l'équipe.",
                    p, "titre", "debut");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            Planned m = planned(current, a);
            List<String> lines = new ArrayList<>();
            lines.add(when(m.start()) + " · " + duration(m.minutes()));
            lines.add(m.mode() == Meeting.Mode.ONLINE ? Messages.t("ai.action.online") : Messages.t("ai.action.inPerson", "location", m.location()));
            lines.add(Messages.t("ai.action.invited", "who", m.audienceLabel()));
            if (m.agenda() != null) lines.add(Messages.t("ai.action.agenda", "agenda", m.agenda()));
            return new Preview(Messages.t("ai.action.plan.title", "title", m.title()), lines);
        }

        public Result execute(CurrentMember current, JsonNode a) {
            Planned m = planned(current, a);
            MeetingService.View view = meetings.create(current,
                    new MeetingService.Plan(m.title(), m.agenda(), m.start(), m.minutes(), m.mode(), m.location(), m.audience()),
                    Meeting.Kind.SCHEDULED, new MeetingService.Link(m.cohortId(), m.enrollmentId(), null), m.members(), List.of());
            return new Result(Messages.t("ai.action.plan.done", "title", m.title()), "seance:" + view.meeting().getId());
        }
    }

    private record Planned(String title, Instant start, int minutes, Meeting.Mode mode, String location, UUID cohortId, UUID enrollmentId,
                           Meeting.Audience audience, Set<UUID> members, String agenda, String audienceLabel) {
    }

    private Planned planned(CurrentMember current, JsonNode a) {
        String title = text(a, "titre", true, 200);
        Instant start = dateTime(a, "debut");
        if (start.isBefore(clock.instant().minusSeconds(3600))) throw new Invalid(Messages.t("ai.action.startPast"));
        int minutes = a.path("duree_minutes").isNumber() ? a.path("duree_minutes").asInt() : 60;
        if (minutes < 15 || minutes > 480) throw new Invalid(Messages.t("ai.action.duration"));
        Meeting.Mode mode = "EN_PRESENTIEL".equals(a.path("mode").asString("")) ? Meeting.Mode.IN_PERSON : Meeting.Mode.ONLINE;
        String location = text(a, "lieu", false, 255);
        if (mode == Meeting.Mode.IN_PERSON && location == null) throw new Invalid(Messages.t("ai.action.location"));
        UUID enrollmentId = uuid(a, "participation_id");
        UUID cohortId = uuid(a, "cohorte_id");
        String invites = a.path("invites").asString(enrollmentId != null ? "PROJET" : cohortId != null ? "COHORTE" : "MEMBRES");
        Set<UUID> members = new LinkedHashSet<>();
        for (JsonNode id : a.path("membres_ids")) members.add(parseUuid(id.asString(""), "membres_ids"));
        String label;
        Meeting.Audience audience;
        if (enrollmentId != null) {
            TrackingService.Journey j = tracking.enrollment(current, enrollmentId);
            cohortId = j.cohort().getId();
            audience = "MEMBRES".equals(invites) ? Meeting.Audience.INVITED : Meeting.Audience.PROJECT;
            label = audience == Meeting.Audience.PROJECT ? Messages.t("ai.action.audience.project", "project", j.project().getName()) : names(members);
        } else if (cohortId != null) {
            Cohort cohort = cohorts.get(current, cohortId);
            audience = "MEMBRES".equals(invites) ? Meeting.Audience.INVITED : Meeting.Audience.COHORT;
            label = audience == Meeting.Audience.COHORT ? Messages.t("ai.action.audience.cohort", "cohort", cohort.getName()) : names(members);
        } else {
            audience = Meeting.Audience.INVITED;
            label = members.isEmpty() ? Messages.t("ai.action.audience.noneYet") : names(members);
        }
        return new Planned(title, start, minutes, mode, location, cohortId, enrollmentId, audience, members,
                text(a, "ordre_du_jour", false, 5000), label);
    }

    /** Déplacer une séance (équipe). */
    private final class MoveMeeting implements Action {
        public String name() { return "deplacer_seance"; }

        public boolean allowed(CurrentMember current) { return staff(current); }

        public ObjectNode tool() {
            ObjectNode p = params();
            prop(p, "seance_id", "string", "Identifiant de la séance");
            prop(p, "debut", "string", "Nouvelle date et heure de début, heure locale, format AAAA-MM-JJTHH:MM");
            prop(p, "duree_minutes", "integer", "Nouvelle durée en minutes, facultatif");
            return define(name(), "Déplacer une séance à une autre date ou heure ; les invités sont prévenus.", p, "seance_id", "debut");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            Meeting m = meetings.get(current, required(a, "seance_id")).meeting();
            if (!meetings.get(current, m.getId()).canManage()) throw new Invalid(Messages.t("ai.action.move.rights"));
            Instant start = dateTime(a, "debut");
            int minutes = a.path("duree_minutes").isNumber() ? a.path("duree_minutes").asInt() : m.getDurationMinutes();
            return new Preview(Messages.t("ai.action.move.title", "title", m.getTitle()), List.of(
                    Messages.t("ai.action.move.before", "when", when(m.getStartsAt())),
                    Messages.t("ai.action.move.after", "when", when(start)) + " · " + duration(minutes),
                    Messages.t("ai.action.guestsNotified")));
        }

        public Result execute(CurrentMember current, JsonNode a) {
            Meeting m = meetings.get(current, required(a, "seance_id")).meeting();
            int minutes = a.path("duree_minutes").isNumber() ? a.path("duree_minutes").asInt() : m.getDurationMinutes();
            meetings.update(current, m.getId(), new MeetingService.Plan(m.getTitle(), m.getDescription(), dateTime(a, "debut"), minutes,
                    m.getMode(), m.getLocation(), m.getAudience()));
            return new Result(Messages.t("ai.action.move.done", "title", m.getTitle()), "seance:" + m.getId());
        }
    }

    /** Annuler une séance (équipe). */
    private final class CancelMeeting implements Action {
        public String name() { return "annuler_seance"; }

        public boolean allowed(CurrentMember current) { return staff(current); }

        public ObjectNode tool() {
            ObjectNode p = params();
            prop(p, "seance_id", "string", "Identifiant de la séance");
            return define(name(), "Annuler une séance à venir ; les invités sont prévenus.", p, "seance_id");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            MeetingService.View v = meetings.get(current, required(a, "seance_id"));
            if (!v.canManage()) throw new Invalid(Messages.t("ai.action.cancel.rights"));
            return new Preview(Messages.t("ai.action.cancel.title", "title", v.meeting().getTitle()),
                    List.of(when(v.meeting().getStartsAt()), Messages.t("ai.action.guestsNotified")));
        }

        public Result execute(CurrentMember current, JsonNode a) {
            MeetingService.View v = meetings.cancel(current, required(a, "seance_id"));
            return new Result(Messages.t("ai.action.cancel.done", "title", v.meeting().getTitle()), "seance:" + v.meeting().getId());
        }
    }

    /** Écrire un message : canal d'un projet, d'une cohorte, ou message privé (tous). */
    private final class SendMessage implements Action {
        public String name() { return "envoyer_message"; }

        public boolean allowed(CurrentMember current) { return true; }

        public ObjectNode tool() {
            ObjectNode p = params();
            enumProp(p, "destinataire", "Où écrire : le canal du projet, le canal de la cohorte, ou une personne en privé",
                    "PROJET", "COHORTE", "PERSONNE");
            prop(p, "participation_id", "string", "Identifiant de participation du projet (destinataire PROJET)");
            prop(p, "cohorte_id", "string", "Identifiant de la cohorte (destinataire COHORTE)");
            prop(p, "membre_id", "string", "Identifiant du membre (destinataire PERSONNE)");
            prop(p, "texte", "string", "Le message, tel qu'il sera envoyé");
            return define(name(), "Envoyer un message dans la messagerie de JAPPO, au nom de la personne.", p, "destinataire", "texte");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            Target t = target(current, a);
            return new Preview(Messages.t("ai.action.message.title", "target", t.label()), List.of(Messages.t("ai.action.quote", "text", text(a, "texte", true, 4000))));
        }

        public Result execute(CurrentMember current, JsonNode a) {
            Target t = target(current, a);
            chat.post(current, t.channelId(), text(a, "texte", true, 4000), null, null);
            return new Result(Messages.t("ai.action.message.done", "target", t.label()), "canal:" + t.channelId());
        }
    }

    private record Target(UUID channelId, String label) {
    }

    private Target target(CurrentMember current, JsonNode a) {
        String kind = a.path("destinataire").asString("");
        switch (kind) {
            case "PERSONNE" -> {
                UUID memberId = required(a, "membre_id");
                if (memberId.equals(current.memberId())) throw new Invalid(Messages.t("ai.action.message.self"));
                ChatService.ChannelView direct = chat.direct(current, memberId);
                return new Target(direct.channel().getId(), Messages.t("ai.action.message.toPerson", "name", name(memberId)));
            }
            case "PROJET" -> {
                TrackingService.Journey j = tracking.enrollment(current, required(a, "participation_id"));
                return chat.list(current).stream()
                        .filter(c -> c.channel().getKind() == Channel.Kind.PROJECT && j.project().getId().equals(c.channel().getProjectId()))
                        .findFirst().map(c -> new Target(c.channel().getId(), Messages.t("ai.action.message.toProject", "project", j.project().getName())))
                        .orElseThrow(() -> new Invalid(Messages.t("ai.action.message.noProjectChannel")));
            }
            case "COHORTE" -> {
                Cohort cohort = staff(current) ? cohorts.get(current, required(a, "cohorte_id")) : null;
                UUID cohortId = cohort != null ? cohort.getId() : required(a, "cohorte_id");
                return chat.list(current).stream()
                        .filter(c -> c.channel().getKind() == Channel.Kind.COHORT && cohortId.equals(c.channel().getCohortId()))
                        .findFirst().map(c -> new Target(c.channel().getId(), Messages.t("ai.action.message.toChannel", "channel", c.title())))
                        .orElseThrow(() -> new Invalid(Messages.t("ai.action.message.noCohortChannel")));
            }
            default -> throw new Invalid("destinataire : PROJET, COHORTE ou PERSONNE.");
        }
    }

    /** Valider un livrable ou demander une correction (équipe). */
    private final class ReviewDeliverable implements Action {
        public String name() { return "relire_livrable"; }

        public boolean allowed(CurrentMember current) { return staff(current); }

        public ObjectNode tool() {
            ObjectNode p = params();
            prop(p, "participation_id", "string", "Identifiant de participation du projet");
            prop(p, "activite_id", "string", "Identifiant de l'activité du livrable");
            enumProp(p, "decision", "Valider le livrable, ou demander une correction", "VALIDER", "DEMANDER_CORRECTION");
            prop(p, "message", "string", "Le retour adressé à l'entrepreneur (obligatoire pour une correction)");
            prop(p, "nouvelle_echeance", "string", "Nouvelle échéance pour la correction, format AAAA-MM-JJ, facultatif");
            return define(name(), "Valider un livrable rendu, ou demander une correction avec un message.", p,
                    "participation_id", "activite_id", "decision");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            DeliverableService.View d = deliverables.get(current, required(a, "participation_id"), required(a, "activite_id"));
            if (!d.rights().canReview()) {
                throw new Invalid(d.status() == DeliverableStatus.SUBMITTED ? Messages.t("ai.action.review.notReviewer")
                        : Messages.t("ai.action.review.notPending"));
            }
            boolean approve = "VALIDER".equals(a.path("decision").asString(""));
            String message = text(a, "message", !approve, 5000);
            List<String> lines = new ArrayList<>();
            lines.add(d.context().project().getName() + " · " + d.context().activity().getTitle());
            if (message != null) lines.add(Messages.t("ai.action.quote", "text", message));
            LocalDate due = date(a, "nouvelle_echeance");
            if (due != null && !approve) lines.add(Messages.t("ai.action.review.newDue", "date", Moment.of(due, "long")));
            return new Preview(Messages.t(approve ? "ai.action.review.approve" : "ai.action.review.requestChanges"), lines);
        }

        public Result execute(CurrentMember current, JsonNode a) {
            UUID enrollmentId = required(a, "participation_id");
            UUID activityId = required(a, "activite_id");
            boolean approve = "VALIDER".equals(a.path("decision").asString(""));
            if (approve) deliverables.approve(current, enrollmentId, activityId, text(a, "message", false, 5000));
            else deliverables.requestChanges(current, enrollmentId, activityId, text(a, "message", true, 5000), date(a, "nouvelle_echeance"));
            return new Result(Messages.t(approve ? "ai.action.review.approved" : "ai.action.review.changesRequested"),
                    "livrable:" + enrollmentId + ":" + activityId);
        }
    }

    /** Inviter un entrepreneur dans une cohorte (équipe). */
    private final class InviteEntrepreneur implements Action {
        public String name() { return "inviter_entrepreneur"; }

        public boolean allowed(CurrentMember current) { return staff(current); }

        public ObjectNode tool() {
            ObjectNode p = params();
            prop(p, "email", "string", "Adresse email de l'entrepreneur");
            prop(p, "cohorte_id", "string", "Identifiant de la cohorte");
            prop(p, "nom_du_projet", "string", "Nom de son projet");
            return define(name(), "Inviter un entrepreneur à rejoindre une cohorte avec son projet ; il reçoit un email.", p,
                    "email", "cohorte_id", "nom_du_projet");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            Cohort cohort = cohorts.get(current, required(a, "cohorte_id"));
            String email = email(a);
            return new Preview(Messages.t("ai.action.invite.title", "email", email), List.of(
                    Messages.t("ai.action.invite.cohort", "cohort", cohort.getName()),
                    Messages.t("ai.action.invite.project", "project", text(a, "nom_du_projet", true, 200)),
                    Messages.t("ai.action.invite.emailSent")));
        }

        public Result execute(CurrentMember current, JsonNode a) {
            InvitationService.CreationResult r = invitations.create(current, List.of(new InvitationService.NewInvitation(email(a),
                    MemberRole.PARTICIPANT, text(a, "nom_du_projet", true, 200), required(a, "cohorte_id")))).getFirst();
            if (r.errorCode() != null) throw new Invalid(r.errorMessage()); // déjà rédigé dans la langue de la personne
            return new Result(Messages.t("ai.action.invite.done", "email", r.email()), null);
        }
    }

    /** Marquer une activité sans livrable comme faite (porteur, et l'équipe). */
    private final class MarkDone implements Action {
        public String name() { return "marquer_activite_faite"; }

        public boolean allowed(CurrentMember current) { return true; }

        public ObjectNode tool() {
            ObjectNode p = params();
            prop(p, "participation_id", "string", "Identifiant de participation du projet");
            prop(p, "activite_id", "string", "Identifiant de l'activité (sans livrable)");
            return define(name(), "Marquer comme faite une activité qui n'a pas de livrable.", p, "participation_id", "activite_id");
        }

        public Preview preview(CurrentMember current, JsonNode a) {
            CohortActivity activity = activity(current, a);
            if (activity.getDeliverableFormat() != null) {
                throw new Invalid(Messages.t("ai.action.done.hasDeliverable"));
            }
            return new Preview(Messages.t("ai.action.done.title", "activity", activity.getTitle()), List.of(Messages.t("ai.action.done.coachSees")));
        }

        public Result execute(CurrentMember current, JsonNode a) {
            CohortActivity activity = activity(current, a);
            tracking.setCompleted(current, required(a, "participation_id"), activity.getId(), true);
            return new Result(Messages.t("ai.action.done.done", "activity", activity.getTitle()), null);
        }
    }

    private CohortActivity activity(CurrentMember current, JsonNode a) {
        UUID activityId = required(a, "activite_id");
        return tracking.enrollment(current, required(a, "participation_id")).view().progress().steps().stream()
                .flatMap(s -> s.activities().stream()).map(Progress.ActivityStatus::activity)
                .filter(x -> x.getId().equals(activityId)).findFirst()
                .orElseThrow(() -> new Invalid(Messages.t("ai.action.done.notInJourney")));
    }

    // ================================================================== outils

    private ZoneId zone() {
        return cohorts.zone();
    }

    private String name(UUID memberId) {
        People.Person p = people.of(Set.of(memberId)).get(memberId);
        if (p == null) throw new Invalid("Membre introuvable : " + memberId);
        return (p.firstName() + " " + p.lastName()).strip();
    }

    private String names(Set<UUID> ids) {
        if (ids.isEmpty()) return Messages.t("ai.action.audience.nobody");
        return String.join(", ", ids.stream().map(this::name).toList());
    }

    private Instant dateTime(JsonNode a, String field) {
        String raw = a.path(field).asString("").strip();
        if (raw.isEmpty()) throw new Invalid(field + " : indiquez la date et l'heure (AAAA-MM-JJTHH:MM).");
        try {
            String local = raw.length() >= 16 ? raw.substring(0, 16) : raw;
            return LocalDateTime.parse(local).atZone(zone()).toInstant();
        } catch (DateTimeParseException e) {
            throw new Invalid(field + " : format attendu AAAA-MM-JJTHH:MM (reçu « " + raw + " »).");
        }
    }

    private static LocalDate date(JsonNode a, String field) {
        String raw = a.path(field).asString("").strip();
        if (raw.isEmpty()) return null;
        try {
            return LocalDate.parse(raw.length() >= 10 ? raw.substring(0, 10) : raw);
        } catch (DateTimeParseException e) {
            throw new Invalid(field + " : format attendu AAAA-MM-JJ.");
        }
    }

    /** Un texte destiné à des personnes : les identifiants techniques que le modèle y aurait laissés sont retirés. */
    private static String text(JsonNode a, String field, boolean required, int max) {
        String value = TECHNICAL_ID.matcher(a.path(field).asString("")).replaceAll("").strip();
        if (value.isEmpty()) {
            if (required) throw new Invalid(field + " est obligatoire.");
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static String email(JsonNode a) {
        String email = text(a, "email", true, 254).toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) throw new Invalid("Adresse email invalide : " + email);
        return email;
    }

    private static UUID uuid(JsonNode a, String field) {
        String raw = a.path(field).asString("").strip();
        return raw.isEmpty() ? null : parseUuid(raw, field);
    }

    private static UUID required(JsonNode a, String field) {
        UUID id = uuid(a, field);
        if (id == null) throw new Invalid(field + " est obligatoire (identifiant donné dans le contexte).");
        return id;
    }

    private static UUID parseUuid(String raw, String field) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new Invalid(field + " : identifiant invalide « " + raw + " ». Utilisez les identifiants donnés dans le contexte.");
        }
    }

    private static String duration(int minutes) {
        int h = minutes / 60, m = minutes % 60;
        return h == 0 ? m + " min" : m == 0 ? h + " h" : h + " h " + String.format("%02d", m);
    }

    /** « Lundi 30 novembre à 10:00 », dans la langue de la personne (fuseau de la structure). */
    private String when(Instant at) {
        return capitalize(Moment.of(at, zone(), "dayTime").in(Languages.current()));
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static ObjectNode params() {
        ObjectNode p = JSON.createObjectNode();
        p.put("type", "object");
        p.putObject("properties");
        return p;
    }

    private static void prop(ObjectNode params, String name, String type, String description) {
        ((ObjectNode) params.get("properties")).putObject(name).put("type", type).put("description", description);
    }

    private static void enumProp(ObjectNode params, String name, String description, String... values) {
        ObjectNode p = ((ObjectNode) params.get("properties")).putObject(name).put("type", "string").put("description", description);
        ArrayNode list = p.putArray("enum");
        for (String v : values) list.add(v);
    }

    private static void arrayProp(ObjectNode params, String name, String description) {
        ((ObjectNode) params.get("properties")).putObject(name).put("type", "array").put("description", description)
                .putObject("items").put("type", "string");
    }

    private static ObjectNode define(String name, String description, ObjectNode params, String... required) {
        ArrayNode req = params.putArray("required");
        for (String r : required) req.add(r);
        ObjectNode tool = JSON.createObjectNode().put("type", "function");
        tool.putObject("function").put("name", name).put("description", description).set("parameters", params);
        return tool;
    }
}
