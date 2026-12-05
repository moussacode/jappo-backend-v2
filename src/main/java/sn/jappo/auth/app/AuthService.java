package sn.jappo.auth.app;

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
import sn.jappo.shared.security.JwtService;
import sn.jappo.shared.security.SecureTokens;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Inscription, connexion, renouvellement, mot de passe oublié, vérification d'email.
 * L'inscription et le mot de passe oublié répondent de la même façon que l'email existe ou
 * non (pas d'énumération des comptes).
 */
@Service
public class AuthService {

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
            mailer.send(email, "Votre compte JAPPO existe déjà", """
                    Bonjour,

                    Quelqu'un (vous, sans doute) a voulu créer un compte JAPPO avec cette adresse, qui en a déjà un.
                    Connectez-vous ici : %s/connexion
                    Mot de passe oublié ? %s/mot-de-passe-oublie

                    Si vous n'êtes pas à l'origine de cette demande, ignorez ce message.

                    L'équipe JAPPO""".formatted(properties.frontendUrl(), properties.frontendUrl()));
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
            throw ApiException.unauthenticated("Email ou mot de passe incorrect.");
        }
        if (user.getEmailVerifiedAt() == null) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED",
                    "Confirmez d'abord votre adresse email : un lien vous a été envoyé.");
        }
        rateLimiter.reset("login:email:" + normalized);
        return open(user, client);
    }

    /** Connexion Google : compte existant (par sujet Google ou par email vérifié). */
    @Transactional
    public Session loginWithGoogle(String idToken, ClientInfo client) {
        rateLimiter.check("google:ip:" + client.ip(), 10, Duration.ofMinutes(1));
        GoogleTokenVerifier.GoogleIdentity identity = google.verify(idToken)
                .orElseThrow(() -> ApiException.unauthenticated("La connexion Google a échoué."));
        UserAccount user = users.findByGoogleSubject(identity.subject())
                .or(() -> users.findByEmail(UserAccount.normalizeEmail(identity.email())))
                .filter(UserAccount::isActive)
                .orElseThrow(() -> new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "Aucun compte JAPPO n'utilise cette adresse. Créez votre structure ou acceptez une invitation."));
        if (user.getGoogleSubject() == null) user.linkGoogle(identity.subject());
        user.markEmailVerified(clock.instant());
        return open(user, client);
    }

    // La révocation d'une famille réutilisée doit être enregistrée malgré le refus (401).
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawRefreshToken, ClientInfo client) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken, client.userAgent(), client.ip());
        UserAccount user = users.findById(rotation.userId()).filter(UserAccount::isActive)
                .orElseThrow(() -> ApiException.unauthenticated("Votre session a expiré. Reconnectez-vous."));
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
        users.findByEmail(normalized).filter(UserAccount::isActive).ifPresent(user -> {
            String token = createOneTimeToken(user.getId(), OneTimeToken.Purpose.PASSWORD_RESET, RESET_TTL);
            mailer.send(user.getEmail(), "Réinitialiser votre mot de passe JAPPO", """
                    Bonjour %s,

                    Pour choisir un nouveau mot de passe, suivez ce lien (valable 1 heure) :
                    %s/reinitialiser-mot-de-passe?token=%s

                    Si vous n'êtes pas à l'origine de cette demande, ignorez ce message : votre mot de passe ne change pas.

                    L'équipe JAPPO""".formatted(user.getFirstName(), properties.frontendUrl(), token));
        });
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
    public void verifyEmail(String token) {
        OneTimeToken stored = consume(token, OneTimeToken.Purpose.EMAIL_VERIFICATION);
        users.findById(stored.getUserId()).ifPresent(u -> u.markEmailVerified(clock.instant()));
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

    private void sendVerification(UserAccount user) {
        oneTimeTokens.findByUserIdAndPurposeAndConsumedAtIsNull(user.getId(), OneTimeToken.Purpose.EMAIL_VERIFICATION)
                .forEach(t -> t.consume(clock.instant()));
        String token = createOneTimeToken(user.getId(), OneTimeToken.Purpose.EMAIL_VERIFICATION, VERIFICATION_TTL);
        mailer.send(user.getEmail(), "Confirmez votre adresse email JAPPO", """
                Bonjour %s,

                Bienvenue sur JAPPO. Pour activer votre compte, confirmez votre adresse (lien valable 48 heures) :
                %s/verifier-email?token=%s

                L'équipe JAPPO""".formatted(user.getFirstName(), properties.frontendUrl(), token));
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
                "Ce lien n'est plus valable. Faites une nouvelle demande.");
    }
}
