package sn.jappo.auth.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import sn.jappo.shared.security.PlatformRole;
import java.util.UUID;

/** Dépôts du module d'authentification (tables globales, hors structure). */
public final class AuthRepositories {

    private AuthRepositories() {
    }

    public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {
        Optional<UserAccount> findByEmail(String email);

        Optional<UserAccount> findByGoogleSubject(String subject);

        boolean existsByEmail(String email);

        long countByPlatformRole(PlatformRole role);
    }

    public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
        Optional<RefreshToken> findByTokenHash(String tokenHash);

        List<RefreshToken> findByFamilyId(UUID familyId);

        List<RefreshToken> findByUserIdAndRevokedAtIsNull(UUID userId);

        @Modifying
        @Query("delete from RefreshToken t where t.expiresAt < :before")
        int deleteExpired(Instant before);
    }

    public interface OneTimeTokenRepository extends JpaRepository<OneTimeToken, UUID> {
        Optional<OneTimeToken> findByTokenHash(String tokenHash);

        List<OneTimeToken> findByUserIdAndPurposeAndConsumedAtIsNull(UUID userId, OneTimeToken.Purpose purpose);

        @Modifying
        @Query("delete from OneTimeToken t where t.expiresAt < :before")
        int deleteExpired(Instant before);
    }
}
