package sn.jappo.auth.app;

import sn.jappo.shared.i18n.Languages;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.error.ApiException;

import java.util.List;
import java.util.UUID;

/** « Mon compte » : profil, structures de la personne, mot de passe. */
@Service
public class MeService {

    public record Me(UserAccount user, List<AccountMemberships.Membership> memberships) {
    }

    private final UserAccountRepository users;
    private final AccountMemberships memberships;
    private final PasswordEncoder encoder;
    private final PasswordPolicy passwordPolicy;
    private final RefreshTokenService refreshTokens;

    public MeService(UserAccountRepository users, AccountMemberships memberships, PasswordEncoder encoder, PasswordPolicy passwordPolicy,
                     RefreshTokenService refreshTokens) {
        this.users = users;
        this.memberships = memberships;
        this.encoder = encoder;
        this.passwordPolicy = passwordPolicy;
        this.refreshTokens = refreshTokens;
    }

    /** Le profil et la liste des structures actives. */
    public Me me(UUID userId) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        return new Me(user, memberships.activeMemberships(userId));
    }

    @Transactional
    public UserAccount update(UUID userId, String firstName, String lastName, String locale) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        if (firstName != null || lastName != null) {
            user.rename(firstName == null ? user.getFirstName() : firstName, lastName == null ? user.getLastName() : lastName);
        }
        if (locale != null) {
            String language = Languages.normalize(locale);
            if (language == null) throw ApiException.invalid("locale", "UNSUPPORTED", "Langue non prise en charge.");
            user.setLocale(language);
        }
        return user;
    }

    /** Change le mot de passe et révoque toutes les autres sessions. */
    @Transactional
    public UserAccount changePassword(UUID userId, String currentPassword, String newPassword) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        if (user.getPasswordHash() == null || !encoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.invalid("currentPassword", "WRONG_PASSWORD", "Le mot de passe actuel est incorrect.");
        }
        passwordPolicy.check(newPassword, user.getEmail());
        user.setPasswordHash(encoder.encode(newPassword));
        user.revokeAllTokens();
        refreshTokens.revokeAll(userId);
        return user;
    }
}
