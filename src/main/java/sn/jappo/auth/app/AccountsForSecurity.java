package sn.jappo.auth.app;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.shared.security.AccessTokenUsers;
import sn.jappo.shared.security.AuthUser;

import java.util.Optional;
import java.util.UUID;

/** Les comptes pour la sécurité (shared.security.AccessTokenUsers). */
@Component
class AccountsForSecurity implements AccessTokenUsers {

    private final UserAccountRepository users;

    AccountsForSecurity(UserAccountRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuthUser> activeUser(UUID userId, int tokenVersion) {
        return users.findById(userId)
                .filter(u -> u.isActive() && u.getTokenVersion() == tokenVersion)
                .map(u -> new AuthUser(u.getId(), u.getEmail(), u.getPlatformRole()));
    }
}
