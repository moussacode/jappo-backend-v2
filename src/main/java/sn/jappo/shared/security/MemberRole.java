package sn.jappo.shared.security;

import sn.jappo.shared.i18n.Text;

/** Rôle d'un membre dans sa structure. Interface : Admin, Coach, Entrepreneur. */
public enum MemberRole {
    ADMIN,
    FACILITATOR,
    PARTICIPANT;

    /** Nom du rôle pour les personnes (« coach », « entrepreneur »…), dans la langue du lecteur. */
    public Text label() {
        return Text.of(switch (this) {
            case ADMIN -> "role.admin";
            case FACILITATOR -> "role.facilitator";
            case PARTICIPANT -> "role.participant";
        });
    }
}
