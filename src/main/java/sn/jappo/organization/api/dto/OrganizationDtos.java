package sn.jappo.organization.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.organization.app.InvitationService;
import sn.jappo.organization.app.MemberService;
import sn.jappo.organization.domain.Invitation;
import sn.jappo.organization.domain.Organization;
import sn.jappo.shared.security.MemberRole;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Corps des requêtes et réponses du module Structure. */
public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    /** Inscription : la personne et sa structure. */
    public record SignupRequest(
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 150) String organizationName,
            /** ORGANIZATION (défaut) : une structure ; COACH : l'espace d'un coach indépendant ; ACCOUNT : le compte seul (entrepreneur). */
            SignupKind kind) {
    }

    public enum SignupKind { ORGANIZATION, COACH, ACCOUNT }

    /** Espace coach d'une personne déjà inscrite ; nom facultatif (par défaut, son nom). */
    public record CoachSpaceRequest(@Size(max = 150) String name) {
    }

    public record CoachSpaceResponse(UUID organizationId, String organizationSlug) {
    }

    public record OrganizationResponse(UUID id, String name, String slug, String description, String email, String phone,
                                       String website, String countryCode, String city, String timezone,
                                       int stalledThresholdDays, int reviewDelayDays, Organization.Type type,
                                       Integer foundedYear, String linkedinUrl, String address, boolean hasLogo,
                                       String defaultLocale) {
        public static OrganizationResponse of(Organization o) {
            return new OrganizationResponse(o.getId(), o.getName(), o.getSlug(), o.getDescription(), o.getEmail(),
                    o.getPhone(), o.getWebsite(), o.getCountryCode(), o.getCity(), o.getTimezone(),
                    o.getStalledThresholdDays(), o.getReviewDelayDays(), o.getType(), o.getFoundedYear(), o.getLinkedinUrl(),
                    o.getAddress(), o.getLogoFileId() != null, o.getDefaultLocale());
        }
    }

    public record UpdateOrganizationRequest(
            @Size(min = 2, max = 150) String name,
            @Size(max = 1000) String description,
            @Email @Size(max = 254) String email,
            @Size(max = 30) String phone,
            @Size(max = 255) @Pattern(regexp = "^$|^https?://.*", message = "{validation.url}") String website,
            @Pattern(regexp = "^$|^[A-Za-z]{2}$", message = "{validation.country}") String countryCode,
            @Size(max = 100) String city,
            @Size(max = 64) String timezone,
            @Min(Organization.STALLED_MIN) @Max(Organization.STALLED_MAX) Integer stalledThresholdDays,
            @Min(Organization.REVIEW_MIN) @Max(Organization.REVIEW_MAX) Integer reviewDelayDays,
            /** Organization.Type ; vide : effacer. */
            @Size(max = 30) String type,
            /** 0 : effacer. */
            Integer foundedYear,
            @Size(max = 255) @Pattern(regexp = "^$|^https?://.*", message = "{validation.url}") String linkedinUrl,
            @Size(max = 255) String address,
            /** fr ou en. */
            @Size(max = 10) String defaultLocale) {
    }

    public record LogoRequest(@NotNull UUID fileId) {
    }

    public record MemberResponse(UUID id, UUID userId, String firstName, String lastName, String email, MemberRole role,
                                 Instant joinedAt) {
        public static MemberResponse of(MemberService.MemberView view) {
            UserAccount u = view.user();
            return new MemberResponse(view.member().getId(), u.getId(), u.getFirstName(), u.getLastName(), u.getEmail(),
                    view.member().getRole(), view.member().getJoinedAt());
        }
    }

    public record ChangeRoleRequest(@NotNull MemberRole role) {
    }

    public record InvitationItem(@NotBlank @Email @Size(max = 254) String email, @NotNull MemberRole role,
                                 @Size(max = 150) String proposedProjectName, UUID cohortId) {
    }

    public record CreateInvitationsRequest(@NotEmpty @Size(max = 100) List<@Valid InvitationItem> items) {
    }

    public record InvitationResponse(UUID id, String email, MemberRole role, Invitation.Status status, UUID cohortId,
                                     String proposedProjectName, UUID invitedByMemberId, Instant expiresAt,
                                     Instant acceptedAt, Instant createdAt) {
        public static InvitationResponse of(Invitation i, Instant now) {
            return new InvitationResponse(i.getId(), i.getEmail(), i.getRole(), i.status(now), i.getCohortId(), i.getProposedProjectName(),
                    i.getInvitedByMemberId(), i.getExpiresAt(), i.getAcceptedAt(), i.getCreatedAt());
        }
    }

    /** Résultat d'un envoi groupé : une ligne par email, réussie (invitation) ou non (erreur). */
    public record InvitationResult(String email, InvitationResponse invitation, String errorCode, String errorMessage) {
        public static InvitationResult of(InvitationService.CreationResult r, Instant now) {
            return new InvitationResult(r.email(), r.invitation() == null ? null : InvitationResponse.of(r.invitation(), now),
                    r.errorCode(), r.errorMessage());
        }
    }

    public record InvitationResults(List<InvitationResult> items) {
    }

    public record PublicInvitationResponse(String organizationName, MemberRole role, String email,
                                           Invitation.Status status, boolean accountExists, String projectName) {
        public static PublicInvitationResponse of(InvitationService.PublicInfo info) {
            return new PublicInvitationResponse(info.organizationName(), info.role(), info.email(), info.status(),
                    info.accountExists(), info.projectName());
        }
    }

    /** Accepter : sans session, prénom, nom et mot de passe pour créer le compte. */
    public record AcceptInvitationRequest(@Size(max = 100) String firstName, @Size(max = 100) String lastName,
                                          @Size(max = 128) String password) {
    }

    public record AcceptedResponse(UUID organizationId, UUID memberId, String accessToken, Long expiresIn) {
    }
}
