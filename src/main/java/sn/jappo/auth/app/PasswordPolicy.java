package sn.jappo.auth.app;

import org.springframework.stereotype.Component;
import sn.jappo.shared.error.ApiException;

import java.util.Locale;
import java.util.Set;

/**
 * Politique de mot de passe (recommandations OWASP / NIST) : 10 caractères minimum,
 * 128 maximum, refus des mots de passe les plus courants et de ceux qui contiennent
 * l'email. Pas de règles de composition imposées.
 */
@Component
public class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_LENGTH = 128;

    /** Mots de passe très courants (extrait des listes publiques de fuites). */
    private static final Set<String> COMMON = Set.of(
            "password", "password1", "password12", "password123", "1234567890", "12345678910", "123456789a",
            "azertyuiop", "qwertyuiop", "motdepasse", "motdepasse1", "jappo12345", "senegal2024", "senegal2025",
            "senegal2026", "dakar12345", "bienvenue1", "bienvenue123", "iloveyou12", "admin12345", "administrator",
            "changeme123", "letmein123", "welcome123", "0123456789", "1111111111", "aaaaaaaaaa", "abcdefghij",
            "azerty1234", "qwerty1234", "passw0rd12", "football12", "soleil1234", "doudou1234");

    public void check(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw ApiException.invalid("password", "PASSWORD_TOO_SHORT",
                    "Le mot de passe doit contenir au moins " + MIN_LENGTH + " caractères.");
        }
        if (password.length() > MAX_LENGTH) {
            throw ApiException.invalid("password", "PASSWORD_TOO_LONG",
                    "Le mot de passe ne doit pas dépasser " + MAX_LENGTH + " caractères.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower)) {
            throw ApiException.invalid("password", "PASSWORD_TOO_COMMON",
                    "Ce mot de passe est trop courant. Choisissez-en un autre.");
        }
        String localPart = email == null ? "" : email.toLowerCase(Locale.ROOT).split("@")[0];
        if (localPart.length() >= 4 && lower.contains(localPart)) {
            throw ApiException.invalid("password", "PASSWORD_CONTAINS_EMAIL",
                    "Le mot de passe ne doit pas contenir votre adresse email.");
        }
    }
}
