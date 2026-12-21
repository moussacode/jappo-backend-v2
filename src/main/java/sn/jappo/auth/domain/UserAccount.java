package sn.jappo.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.time.Instant;
import java.util.Locale;
import sn.jappo.shared.security.PlatformRole;

/** Compte de connexion d'une personne (global : une personne, un compte, plusieurs structures). */
@Entity
@Table(name = "user_account")
public class UserAccount extends BaseEntity {


    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    @Column(name = "google_subject")
    private String googleSubject;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform_role", nullable = false)
    private PlatformRole platformRole = PlatformRole.USER;

    @Column(nullable = false, length = 10)
    private String locale = "fr";

    /** Photo de profil : clé dans le stockage de fichiers, type détecté, date (sert de version). */
    @Column(name = "photo_key", length = 120)
    private String photoKey;

    @Column(name = "photo_type", length = 30)
    private String photoType;

    @Column(name = "photo_updated_at")
    private Instant photoUpdatedAt;

    @Column(name = "token_version", nullable = false)
    private int tokenVersion;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "disabled_at")
    private Instant disabledAt;

    protected UserAccount() {
    }

    public UserAccount(String email, String firstName, String lastName) {
        this.email = normalizeEmail(email);
        this.firstName = firstName.strip();
        this.lastName = lastName.strip();
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public void linkGoogle(String subject) {
        this.googleSubject = subject;
    }

    public void markEmailVerified(Instant at) {
        if (emailVerifiedAt == null) emailVerifiedAt = at;
    }

    /** Invalide tous les jetons d'accès émis jusqu'ici. */
    public void revokeAllTokens() {
        tokenVersion++;
    }

    public void recordLogin(Instant at) {
        lastLoginAt = at;
    }

    /** Corrige l'adresse (jamais vérifiée) : il faudra la vérifier à nouveau. */
    public void changeEmail(String email) {
        this.email = normalizeEmail(email);
        this.emailVerifiedAt = null;
    }

    public void rename(String firstName, String lastName) {
        this.firstName = firstName.strip();
        this.lastName = lastName.strip();
    }

    /** Langue de l'interface, des emails et des notifications (code déjà vérifié). */
    public void setLocale(String locale) {
        this.locale = locale;
    }

    /** Nouvelle photo ; renvoie la clé de l'ancienne (à effacer du stockage), ou null. */
    public String setPhoto(String key, String type, Instant at) {
        String previous = photoKey;
        this.photoKey = key;
        this.photoType = type;
        this.photoUpdatedAt = at;
        return previous;
    }

    /** Retire la photo ; renvoie la clé à effacer du stockage, ou null. */
    public String clearPhoto() {
        return setPhoto(null, null, null);
    }

    public void promoteToSuperAdmin() {
        this.platformRole = PlatformRole.SUPER_ADMIN;
    }

    public void setPlatformRole(PlatformRole role) {
        this.platformRole = role;
    }

    /** Compte bloqué par la plateforme : plus de connexion, sessions en cours coupées. */
    public void disable(Instant at) {
        this.disabledAt = at;
        revokeAllTokens();
    }

    public void enable() {
        this.disabledAt = null;
    }

    public boolean isActive() {
        return disabledAt == null;
    }

    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getGoogleSubject() { return googleSubject; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public Instant getEmailVerifiedAt() { return emailVerifiedAt; }
    public PlatformRole getPlatformRole() { return platformRole; }
    public String getLocale() { return locale; }
    public int getTokenVersion() { return tokenVersion; }
    public Instant getLastLoginAt() { return lastLoginAt; }
    public Instant getDisabledAt() { return disabledAt; }
    public String getPhotoKey() { return photoKey; }
    public String getPhotoType() { return photoType; }
    public Instant getPhotoUpdatedAt() { return photoUpdatedAt; }
}
