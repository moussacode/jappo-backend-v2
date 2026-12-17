package sn.jappo.shared.security;

import java.util.UUID;

/**
 * L'adresse d'un compte a été corrigée avant d'être vérifiée (étape 52, faute de frappe à la
 * réservation). Publié dans la transaction du changement : les modules qui retrouvent des données par
 * l'adresse (réservations des coachs) la suivent.
 */
public record AccountEmailChanged(UUID userId, String oldEmail, String newEmail) {
}
