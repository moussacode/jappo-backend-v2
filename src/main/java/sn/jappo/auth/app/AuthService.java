package sn.jappo.auth.app;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.auth.domain.AuthRepositories.OneTimeTokenRepository;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.OneTimeToken;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.AccountEmailChanged;
import sn.jappo.shared.security.JwtService;
import sn.jappo.shared.security.SecureTokens;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.mail.MailText;

/**
 * Inscription, connexion, renouvellement, mot de passe oublié, vérification d'email.
 * L'inscription et le mot de passe oublié répondent de la même façon que l'email existe ou
 * non (pas d'énumération des comptes).
 */
@Service
public class AuthService implements sn.jappo.shared.security.VerificationLinks {

    public record ClientInfo(String ip, String userAgent) {
    }

    /** Session ouverte : jeton d'accès (corps de la réponse) et jeton de renouvellement (cookie). */
    public record Session(String accessToken, long expiresInSeconds, RefreshTokenService.Issued refresh, UUID userId) {
    }

    /** Un compte à créer (inscription). */
    public record NewAccount(String firstName, String lastName, String email, String password) {
    }

    private static final Duration VERIFICATION_TTL = Duration.ofDays(2);
    private static final Duration RESET_TTL = Duration.ofHours(1);

    private final UserAccountRepository users;
    private final OneTimeTokenRepository oneTimeTokens;
    private final RefreshTokenService refreshTokens;
    private final PasswordEncoder encoder;
    private final PasswordPolicy passwordPolicy;
    private final JwtService jwt;
    private final GoogleTokenVerifier google;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final AppProperties properties;
    private final Clock clock;
    /** Empreinte BCrypt réelle : même coût de calcul quand le compte n'existe pas (pas d'énumération). */
    private final String dummyHash;
    private final TransactionTemplate transaction;
    private ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired
    void setEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

    private AccountMemberships memberships;

    @org.springframework.beans.factory.annotation.Autowired
    void setMemberships(AccountMemberships memberships) {
        this.memberships = memberships;
    }

    public AuthService(UserAccountRepository users, OneTimeTokenRepository oneTimeTokens, RefreshTokenService refreshTokens,
                       PasswordEncoder encoder, PasswordPolicy passwordPolicy,
                       JwtService jwt, GoogleTokenVerifier google, Mailer mailer, RateLimiter rateLimiter,
                       AppProperties properties, Clock clock, PlatformTransactionManager transactionManager) {
        this.users = users;
        this.oneTimeTokens = oneTimeTokens;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.passwordPolicy = passwordPolicy;
        this.jwt = jwt;
        this.google = google;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.clock = clock;
        this.dummyHash = encoder.encode(SecureTokens.generate());
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Crée un compte en attente de vérification de l'adresse. Si l'adresse a déjà un compte, rien
     * n'est créé (vide) et la personne en est prévenue par email : l'appelant répond pareil dans
     * les deux cas, sans révéler qu'un compte existe. Hors transaction : l'inscription
     * (organization.SignupService) crée ensuite la structure, puis envoie la vérification.
     */
    public Optional<UUID> register(NewAccount account, ClientInfo client) {
        rateLimiter.check("signup:ip:" + client.ip(), 5, Duration.ofHours(1));
        String email = UserAccount.normalizeEmail(account.email());
        passwordPolicy.check(account.password(), email);
        if (users.existsByEmail(email)) {
            String lang = Languages.current();
            mailer.send(email, Messages.in(lang, "mail.accountExists.subject"),
                    MailText.body(lang, null, "mail.accountExists.body", "url", properties.frontendUrl()));
            return Optional.empty();
        }
        UserAccount created = transaction.execute(s -> {
            UserAccount user = new UserAccount(email, account.firstName(), account.lastName());
            user.setLocale(sn.jappo.shared.i18n.Languages.current());
            user.setPasswordHash(encoder.encode(account.password()));
            return users.save(user);
        });
        return Optional.of(created.getId());
    }

    /**
     * Inscription dans une réservation (étape 52) : le compte est créé et la session ouverte tout de
     * suite, sans attendre la vérification de l'adresse (le lien part par email). Contrairement à
     * l'inscription classique, une adresse déjà connue est signalée (409 ACCOUNT_EXISTS), pour proposer
     * de se connecter à la place : les essais sont limités par IP, plus largement que l'inscription
     * classique (au Sénégal, beaucoup sortent par la même adresse IP : réseau mobile, cybercafé).
     */
    public Session registerAndOpen(NewAccount account, ClientInfo client) {
        rateLimiter.check("quick-signup:ip:" + client.ip(), 20, Duration.ofHours(1));
        String email = UserAccount.normalizeEmail(account.email());
        passwordPolicy.check(account.password(), email);
        if (users.existsByEmail(email)) throw ApiException.conflict("ACCOUNT_EXISTS", "error.auth.accountExists");
        return transaction.execute(s -> {
            UserAccount user = new UserAccount(email, account.firstName(), account.lastName());
            user.setLocale(Languages.current());
            user.setPasswordHash(encoder.encode(account.password()));
            users.save(user);
            sendVerification(user);
            return open(user, client);
        });
    }

    /**
     * Corrige l'adresse d'un compte jamais vérifié (faute de frappe à la réservation) et renvoie le lien
     * de vérification à la nouvelle. 409 EMAIL_VERIFIED (déjà vérifiée : on ne la change pas ici) ou
     * EMAIL_TAKEN.
     */
    @Transactional
    public UserAccount correctUnverifiedEmail(UUID userId, String newEmail) {
        rateLimiter.check("email-correction:" + userId, 5, Duration.ofHours(1));
        UserAccount user = users.findById(userId).filter(UserAccount::isActive).orElseThrow(ApiException::notFound);
        if (user.getEmailVerifiedAt() != null) throw ApiException.conflict("EMAIL_VERIFIED", "error.auth.emailVerified");
        String email = UserAccount.normalizeEmail(newEmail);
        if (email.equals(user.getEmail())) return user;
        if (users.existsByEmail(email)) throw ApiException.conflict("EMAIL_TAKEN", "error.auth.emailTaken");
        String old = user.getEmail();
        user.changeEmail(email);
        users.flush();
        events.publishEvent(new AccountEmailChanged(userId, old, email));
        sendVerification(user);
        return user;
    }

    /** Annule un compte tout juste créé, quand l'inscription n'a pas pu aller au bout. */
    public void discardRegistration(UUID userId) {
        transaction.executeWithoutResult(s -> users.deleteById(userId));
    }

    /** Envoie le lien de vérification d'un compte tout juste créé. */
    public void sendVerification(UUID userId) {
        transaction.executeWithoutResult(s -> sendVerification(users.findById(userId).orElseThrow()));
    }

    @Transactional
    public Session login(String email, String password, ClientInfo client) {
        String normalized = UserAccount.normalizeEmail(email);
        rateLimiter.check("login:ip:" + client.ip(), 5, Duration.ofMinutes(1));
        rateLimiter.check("login:email:" + normalized, 5, Duration.ofMinutes(1));
        UserAccount user = users.findByEmail(normalized).filter(UserAccount::isActive).orElse(null);
        String hash = user == null || user.getPasswordHash() == null ? dummyHash : user.getPasswordHash();
        boolean matches = encoder.matches(password, hash);
        if (user == null || user.getPasswordHash() == null || !matches) {
            throw ApiException.unauthenticated("error.auth.badCredentials");
        }
        // Adresse pas encore vérifiée : un particulier (compte créé en réservant, sans structure) entre quand
        // même, comme sur Preply ; ce qui exige l'adresse attend sa vérification (CoachReads.MINE). Une
        // structure, elle, la vérifie d'abord.
        if (user.getEmailVerifiedAt() == null && !memberships.activeMemberships(user.getId()).isEmpty()) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED",
                    "error.auth.emailNotVerified");
        }
        rateLimiter.reset("login:email:" + normalized);
        return open(user, client);
    }

    /** Connexion Google : compte existant (par sujet Google ou par email vérifié). */
    @Transactional
    public Session loginWithGoogle(String idToken, ClientInfo client) {
        return loginWithGoogle(idToken, client, false);
    }

    /**
     * Connexion Google ; avec {@code create}, un compte est créé s'il n'existe pas (réservation,
     * étape 52) : l'adresse vient de Google, elle est donc déjà vérifiée.
     */
    @Transactional
    public Session loginWithGoogle(String idToken, ClientInfo client, boolean create) {
        rateLimiter.check("google:ip:" + client.ip(), 10, Duration.ofMinutes(1));
        GoogleTokenVerifier.GoogleIdentity identity = google.verify(idToken)
                .orElseThrow(() -> ApiException.unauthenticated("error.auth.googleFailed"));
        UserAccount user = users.findByGoogleSubject(identity.subject())
                .or(() -> users.findByEmail(UserAccount.normalizeEmail(identity.email())))
                .filter(UserAccount::isActive)
                .or(() -> create ? Optional.of(createFromGoogle(identity)) : Optional.empty())
                .orElseThrow(() -> new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "error.auth.noAccount"));
        if (user.getGoogleSubject() == null) user.linkGoogle(identity.subject());
        user.markEmailVerified(clock.instant());
        return open(user, client);
    }

    private UserAccount createFromGoogle(GoogleTokenVerifier.GoogleIdentity identity) {
        String email = UserAccount.normalizeEmail(identity.email());
        // Un compte désactivé avec cette adresse : on n'en recrée pas un autre.
        if (users.existsByEmail(email)) throw ApiException.unauthenticated("error.auth.googleFailed");
        String first = identity.firstName() == null || identity.firstName().isBlank() ? email.substring(0, email.indexOf('@'))
                : identity.firstName();
        UserAccount user = new UserAccount(email, first, identity.lastName() == null ? "" : identity.lastName());
        user.setLocale(Languages.current());
        user.linkGoogle(identity.subject());
        return users.save(user);
    }

    // La révocation d'une famille réutilisée doit être enregistrée malgré le refus (401).
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawRefreshToken, ClientInfo client) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken, client.userAgent(), client.ip());
        UserAccount user = users.findById(rotation.userId()).filter(UserAccount::isActive)
                .orElseThrow(() -> ApiException.unauthenticated("error.auth.sessionExpired"));
        return new Session(jwt.issue(user.getId(), user.getTokenVersion()), jwt.ttl().toSeconds(), rotation.issued(), user.getId());
    }

    public void logout(String rawRefreshToken) {
        if (rawRefreshToken != null) refreshTokens.revokeFamily(rawRefreshToken);
    }

    @Transactional
    public void logoutEverywhere(UUID userId) {
        users.findById(userId).ifPresent(UserAccount::revokeAllTokens);
        refreshTokens.revokeAll(userId);
    }

    @Transactional
    public void forgotPassword(String email, ClientInfo client) {
        String normalized = UserAccount.normalizeEmail(email);
        rateLimiter.check("forgot:email:" + normalized, 3, Duration.ofHours(1));
        rateLimiter.check("forgot:ip:" + client.ip(), 10, Duration.ofHours(1));
        users.findByEmail(normalized).filter(UserAccount::isActive).ifPresent(user -> sendPasswordReset(user, Languages.current()));
    }

    /**
     * Envoyés par l'équipe de la plateforme (console) : lien de mot de passe ou de vérification, dans la
     * langue de la personne. Faux si le compte est bloqué (ou déjà vérifié, pour la vérification).
     */
    @Transactional
    public boolean sendPasswordResetFor(UUID userId) {
        return users.findById(userId).filter(UserAccount::isActive)
                .map(user -> { sendPasswordReset(user, Languages.orDefault(user.getLocale())); return true; }).orElse(false);
    }

    @Transactional
    public boolean sendVerificationFor(UUID userId) {
        return users.findById(userId).filter(u -> u.isActive() && u.getEmailVerifiedAt() == null)
                .map(user -> { sendVerification(user, Languages.orDefault(user.getLocale())); return true; }).orElse(false);
    }

    private void sendPasswordReset(UserAccount user, String lang) {
        String token = createOneTimeToken(user.getId(), OneTimeToken.Purpose.PASSWORD_RESET, RESET_TTL);
        mailer.send(user.getEmail(), Messages.in(lang, "mail.passwordReset.subject"),
                MailText.body(lang, user.getFirstName(), "mail.passwordReset.body", "url", properties.frontendUrl(), "token", token));
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        OneTimeToken stored = consume(token, OneTimeToken.Purpose.PASSWORD_RESET);
        UserAccount user = users.findById(stored.getUserId()).orElseThrow(AuthService::invalidLink);
        passwordPolicy.check(newPassword, user.getEmail());
        user.setPasswordHash(encoder.encode(newPassword));
        user.markEmailVerified(clock.instant()); // le lien prouve l'accès à la boîte mail
        user.revokeAllTokens();
        refreshTokens.revokeAll(user.getId());
    }

    @Transactional
    public Session verifyEmail(String token, ClientInfo client) {
        OneTimeToken stored = consume(token, OneTimeToken.Purpose.EMAIL_VERIFICATION);
        UserAccount user = users.findById(stored.getUserId()).filter(UserAccount::isActive)
                .orElseThrow(() -> ApiException.unauthenticated("error.auth.sessionExpired"));
        user.markEmailVerified(clock.instant());
        // Le lien prouve que la boîte est à la personne : on la fait entrer sans redemander le mot de passe.
        return open(user, client);
    }

    @Transactional
    public void resendVerification(String email, ClientInfo client) {
        String normalized = UserAccount.normalizeEmail(email);
        rateLimiter.check("verify:email:" + normalized, 3, Duration.ofHours(1));
        rateLimiter.check("verify:ip:" + client.ip(), 10, Duration.ofHours(1));
        users.findByEmail(normalized)
                .filter(u -> u.isActive() && u.getEmailVerifiedAt() == null)
                .ifPresent(this::sendVerification);
    }

    /** Ouvre une session pour un compte déjà authentifié (connexion, invitation acceptée). */
    @Transactional
    public Session open(UserAccount user, ClientInfo client) {
        user.recordLogin(clock.instant());
        RefreshTokenService.Issued refresh = refreshTokens.issue(user.getId(), client.userAgent(), client.ip());
        return new Session(jwt.issue(user.getId(), user.getTokenVersion()), jwt.ttl().toSeconds(), refresh, user.getId());
    }

    /** Sa propre transaction : souvent appelée juste après la validation d'une autre (envoi du billet). */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public String verificationLink(UUID userId) {
        return users.findById(userId).filter(u -> u.isActive() && u.getEmailVerifiedAt() == null)
                .map(u -> properties.frontendUrl() + "/verifier-email?token="
                        + createOneTimeToken(u.getId(), OneTimeToken.Purpose.EMAIL_VERIFICATION, VERIFICATION_TTL))
                .orElse(null);
    }

    private void sendVerification(UserAccount user) {
        sendVerification(user, Languages.current());
    }

    private void sendVerification(UserAccount user, String lang) {
        oneTimeTokens.findByUserIdAndPurposeAndConsumedAtIsNull(user.getId(), OneTimeToken.Purpose.EMAIL_VERIFICATION)
                .forEach(t -> t.consume(clock.instant()));
        String token = createOneTimeToken(user.getId(), OneTimeToken.Purpose.EMAIL_VERIFICATION, VERIFICATION_TTL);
        mailer.send(user.getEmail(), Messages.in(lang, "mail.verifyEmail.subject"),
                MailText.body(lang, user.getFirstName(), "mail.verifyEmail.body", "url", properties.frontendUrl(), "token", token));
    }

    private String createOneTimeToken(UUID userId, OneTimeToken.Purpose purpose, Duration ttl) {
        String raw = SecureTokens.generate();
        oneTimeTokens.save(new OneTimeToken(userId, purpose, SecureTokens.hash(raw), clock.instant().plus(ttl)));
        return raw;
    }

    private OneTimeToken consume(String raw, OneTimeToken.Purpose purpose) {
        Instant now = clock.instant();
        OneTimeToken stored = oneTimeTokens.findByTokenHash(SecureTokens.hash(raw))
                .filter(t -> t.getPurpose() == purpose && t.isUsable(now))
                .orElseThrow(AuthService::invalidLink);
        stored.consume(now);
        return stored;
    }

    private static ApiException invalidLink() {
        return new ApiException(org.springframework.http.HttpStatus.GONE, "LINK_EXPIRED",
                "error.auth.linkExpired");
    }
}
