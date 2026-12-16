package sn.jappo.platform.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.platform.read.PlatformReads;
import sn.jappo.shared.security.PlatformRole;

import java.util.List;

/** Corps et réponses de la console de la plateforme (docs/api.md, § 8.11). */
public final class PlatformDtos {

    private PlatformDtos() {
    }

    /** Motif obligatoire : il est noté au journal. */
    public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    /** Motif facultatif (réactiver, débloquer). */
    public record HiddenRequest(boolean hidden, @Size(max = 500) String reason) {
    }

    public record OptionalReasonRequest(@Size(max = 500) String reason) {
    }

    /** Coach à la une jusqu'à `until` ; null le retire. */
    public record FeaturedRequest(java.time.Instant until, @Size(max = 500) String reason) {
    }

    public record RoleRequest(@NotNull PlatformRole role, @Size(max = 400) String reason) {
    }

    public record OrganizationDetail(PlatformReads.OrganizationProfile organization, List<PlatformReads.MemberRow> members,
                                     List<PlatformReads.AuditRow> history) {
    }

    public record AccountDetail(PlatformReads.AccountRow account, List<PlatformReads.MembershipRow> memberships,
                                List<PlatformReads.AuditRow> history) {
    }
}
