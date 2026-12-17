package sn.jappo.shared.security;

import java.util.UUID;

/**
 * Un lien pour vérifier l'adresse d'un compte, à glisser dans un autre email (le billet d'une
 * réservation, étape 52). Fourni par le module auth : les autres modules ne le connaissent pas.
 */
public interface VerificationLinks {

    /** Un nouveau lien, valable 48 h, sans annuler ceux déjà envoyés ; null si l'adresse est déjà vérifiée. */
    String verificationLink(UUID userId);
}
