package sn.jappo.auth.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.PlatformRole;

import java.time.Clock;
import java.util.UUID;

/**
 * Les comptes vus par l'équipe de la plateforme (console) : bloquer, débloquer, rôle sur la
 * plateforme. Les droits et le journal sont vérifiés et tenus par le module platform.
 */
@Service
public class PlatformAccounts {

    private final UserAccountRepository users;
    private final RefreshTokenService refreshTokens;
    private final Clock clock;

    public PlatformAccounts(UserAccountRepository users, RefreshTokenService refreshTokens, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.clock = clock;
    }

    public record Account(UUID id, String email, PlatformRole role) {
    }

    @Transactional(readOnly = true)
    public Account get(UUID userId) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        return new Account(user.getId(), user.getEmail(), user.getPlatformRole());
    }

    /** Bloque le compte : plus de connexion, sessions en cours coupées. */
    @Transactional
    public void block(UUID userId) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        user.disable(clock.instant());
        refreshTokens.revokeAll(userId);
    }

    @Transactional
    public void unblock(UUID userId) {
        users.findById(userId).orElseThrow(ApiException::notFound).enable();
    }

    /** Change le rôle sur la plateforme ; la plateforme garde toujours au moins un super-admin. */
    @Transactional
    public void setRole(UUID userId, PlatformRole role) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        if (user.getPlatformRole() == PlatformRole.SUPER_ADMIN && role != PlatformRole.SUPER_ADMIN
                && users.countByPlatformRole(PlatformRole.SUPER_ADMIN) <= 1) {
            throw ApiException.conflict("LAST_SUPER_ADMIN", "error.platform.lastSuperAdmin");
        }
        user.setPlatformRole(role);
    }
}
