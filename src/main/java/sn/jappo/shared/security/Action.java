package sn.jappo.shared.security;

import sn.jappo.organization.domain.MemberRole;

import java.util.EnumSet;
import java.util.Set;

import static sn.jappo.organization.domain.MemberRole.ADMIN;
import static sn.jappo.organization.domain.MemberRole.FACILITATOR;
import static sn.jappo.organization.domain.MemberRole.PARTICIPANT;

/**
 * Actions protégées des routes /orgs/{orgId}/… et rôles autorisés au niveau de la route.
 * Les règles qui dépendent de l'objet (auteur d'une invitation, coach d'une cohorte…)
 * sont vérifiées ensuite par la politique d'accès du module. Tableau de référence :
 * docs/api.md, § 8.
 */
public enum Action {
    ORGANIZATION_VIEW(ADMIN, FACILITATOR, PARTICIPANT),
    ORGANIZATION_UPDATE(ADMIN),
    MEMBER_LIST(ADMIN, FACILITATOR),
    MEMBER_VIEW(ADMIN, FACILITATOR),
    MEMBER_UPDATE(ADMIN),
    MEMBER_REMOVE(ADMIN),
    INVITATION_LIST(ADMIN, FACILITATOR),
    INVITATION_CREATE(ADMIN, FACILITATOR),
    INVITATION_MANAGE(ADMIN, FACILITATOR),
    /** Voir les programmes et leur contenu. */
    PROGRAM_VIEW(ADMIN, FACILITATOR),
    /** Créer, renommer, chaîner, dupliquer, archiver, supprimer un programme ; choisir ses éditeurs. */
    PROGRAM_MANAGE(ADMIN),
    /** Modifier les étapes et activités : l'admin, ou un coach éditeur du programme (ProgramPolicy). */
    CONTENT_EDIT(ADMIN, FACILITATOR),
    /** Voir les cohortes (le coach : les siennes, CohortPolicy) et leurs projets. */
    COHORT_VIEW(ADMIN, FACILITATOR),
    /** Rapports et exports pour les bailleurs : l'admin, un coach sur ses cohortes. */
    REPORT_VIEW(ADMIN, FACILITATOR),
    /** Assistant IA : tuteur pour l'entrepreneur, assistant pour l'équipe. Ses conversations à soi. */
    ASSISTANT(ADMIN, FACILITATOR, PARTICIPANT),
    /** Lancer, modifier, clore, supprimer une cohorte ; choisir ses coachs. */
    COHORT_MANAGE(ADMIN),
    /** Ajuster le planning (échéances) : l'admin et les coachs de la cohorte. */
    COHORT_PLAN(ADMIN, FACILITATOR),
    /** Suivre une participation : contenu de la cohorte, activités marquées faites (porteur, coach, admin). */
    PROGRESS_TRACK(ADMIN, FACILITATOR, PARTICIPANT),
    /** Mon parcours. */
    JOURNEY_VIEW(PARTICIPANT),
    /** Voir un livrable, ses versions et son fil ; commenter (porteur, coach de la cohorte, admin : DeliverablePolicy). */
    DELIVERABLE_VIEW(ADMIN, FACILITATOR, PARTICIPANT),
    /** Rendre un livrable, gérer son brouillon : les porteurs du projet. */
    DELIVERABLE_SUBMIT(PARTICIPANT),
    /** Demander une correction, valider, rouvrir : l'admin et les coachs de la cohorte. */
    DELIVERABLE_REVIEW(ADMIN, FACILITATOR),
    /** Téléverser un fichier (privé à son auteur tant qu'il n'est joint à rien). */
    FILE_UPLOAD(ADMIN, FACILITATOR, PARTICIPANT),
    /** Modifier la fiche d'un projet et ses porteurs : les porteurs et l'admin (ProjectService). */
    PROJECT_EDIT(ADMIN, PARTICIPANT),
    /** Gérer la bibliothèque de ressources et joindre des ressources aux activités : l'admin et les coachs. */
    RESOURCE_MANAGE(ADMIN, FACILITATOR),
    /** Télécharger le fichier d'une ressource (l'entrepreneur : s'il est joint à ses activités, ResourceService). */
    RESOURCE_VIEW(ADMIN, FACILITATOR, PARTICIPANT),
    /** Ses propres ressources (page Ressources) : chacun les siennes, et celles partagées avec ses projets. */
    PERSONAL_RESOURCES(ADMIN, FACILITATOR, PARTICIPANT),
    /** Messagerie : lire et écrire dans ses canaux, conversations privées (ChatService). */
    CHAT(ADMIN, FACILITATOR, PARTICIPANT),
    /** Créer un canal thématique : l'admin ; un coach, pour une de ses cohortes. */
    CHAT_CHANNEL_CREATE(ADMIN, FACILITATOR),
    /** Voir les séances (l'admin : toutes ; les autres : les leurs, MeetingService). */
    MEETING_VIEW(ADMIN, FACILITATOR, PARTICIPANT),
    /** Planifier une séance : l'admin ; un coach, dans ses cohortes. */
    MEETING_PLAN(ADMIN, FACILITATOR),
    /** Modifier, annuler, participants, présence, compte rendu : l'admin et l'animateur (MeetingService). */
    MEETING_MANAGE(ADMIN, FACILITATOR),
    /** Entrer dans la salle de visio : participants, animateur, admin. */
    MEETING_JOIN(ADMIN, FACILITATOR, PARTICIPANT),
    /** Ses notifications (la cloche) : chacun ne voit que les siennes. */
    NOTIFICATION_VIEW(ADMIN, FACILITATOR, PARTICIPANT);

    private final Set<MemberRole> roles;

    Action(MemberRole first, MemberRole... others) {
        this.roles = EnumSet.of(first, others);
    }

    public boolean allows(MemberRole role) {
        return roles.contains(role);
    }

    public Set<MemberRole> roles() {
        return roles;
    }
}
