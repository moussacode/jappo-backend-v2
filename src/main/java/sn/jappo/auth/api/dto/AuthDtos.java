package sn.jappo.auth.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.jappo.auth.app.AccountMemberships;
import sn.jappo.auth.app.MeService;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.security.MemberRole;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.jappo.shared.security.PlatformRole;

/** Corps des requêtes et réponses du module d'authentification et de « Mon compte ». */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {
    }

    /** {@code create} : créer le compte s'il n'existe pas (réservation, étape 52). */
    public record GoogleRequest(@NotBlank @Size(max = 4096) String idToken, Boolean create) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    /** Créer son compte dans une réservation : la session s'ouvre tout de suite (étape 52). */
    public record QuickSignupRequest(@NotBlank @Size(max = 100) String firstName, @NotBlank @Size(max = 100) String lastName,
                                     @NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {
    }

    public record TokenRequest(@NotBlank @Size(max = 100) String token) {
    }

    public record ResetPasswordRequest(@NotBlank @Size(max = 100) String token, @NotBlank @Size(max = 128) String password) {
    }

    /** Champs facultatifs : null laisse tel quel. */
    public record UpdateMeRequest(@Size(max = 100) @Pattern(regexp = "(?s).*\\S.*", message = "{validation.firstName}") String firstName,
                                  @Size(max = 100) @Pattern(regexp = "(?s).*\\S.*", message = "{validation.lastName}") String lastName,
                                  /** Langue : fr ou en. */
                                  @Size(max = 10) String locale) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                        @NotBlank @Size(max = 128) String newPassword) {
    }

    /** Message de confirmation, identique que le compte existe ou non. */
    public record Accepted(String message) {
    }

    public record SessionResponse(String accessToken, long expiresIn, UUID userId) {
    }

    public record MembershipResponse(UUID organizationId, String organizationName, String organizationSlug,
                                     UUID memberId, MemberRole role, boolean organizationHasLogo, String organizationType) {
        static MembershipResponse of(AccountMemberships.Membership m) {
            return new MembershipResponse(m.organizationId(), m.organizationName(), m.organizationSlug(), m.memberId(), m.role(),
                    m.organizationHasLogo(), m.organizationType());
        }
    }

    public record MeResponse(UUID id, String email, String firstName, String lastName, String locale,
                             boolean emailVerified, boolean superAdmin, PlatformRole platformRole, Instant createdAt,
                             List<MembershipResponse> memberships, Long photoVersion) {
        public static MeResponse of(MeService.Me me) {
            UserAccount u = me.user();
            return new MeResponse(u.getId(), u.getEmail(), u.getFirstName(), u.getLastName(), u.getLocale(),
                    u.getEmailVerifiedAt() != null, u.getPlatformRole() == PlatformRole.SUPER_ADMIN,
                    u.getPlatformRole(), u.getCreatedAt(), me.memberships().stream().map(MembershipResponse::of).toList(),
                    u.getPhotoUpdatedAt() == null ? null : u.getPhotoUpdatedAt().toEpochMilli());
        }
    }
}
