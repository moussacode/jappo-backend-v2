package sn.jappo.platform.app;

import sn.jappo.coach.app.CoachDirectoryService;
import sn.jappo.coach.app.CoachReviewService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.app.AuthService;
import sn.jappo.auth.app.PlatformAccounts;
import sn.jappo.organization.app.PlatformOrganizations;
import sn.jappo.platform.domain.PlatformAuditEntry;
import sn.jappo.platform.domain.PlatformAuditEntry.Action;
import sn.jappo.platform.domain.PlatformAuditEntry.TargetType;
import sn.jappo.platform.domain.PlatformAuditRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.AuthUser;
import sn.jappo.shared.security.PlatformRole;

import java.util.UUID;

/**
 * Actions de la console de la plateforme. Chacune est notée au journal. Le support envoie les liens
 * (mot de passe, vérification) ; seul le super-admin suspend une structure, bloque un compte ou
 * change un rôle sur la plateforme.
 */
@Service
public class PlatformConsole {

    private final PlatformOrganizations organizations;
    private final PlatformAccounts accounts;
    private final AuthService auth;
    private final PlatformAuditRepository audit;
    private final CoachDirectoryService coaches;
    private final CoachReviewService reviewService;

    public PlatformConsole(PlatformOrganizations organizations, PlatformAccounts accounts, AuthService auth,
                           PlatformAuditRepository audit, CoachDirectoryService coaches, CoachReviewService reviewService) {
        this.coaches = coaches;
        this.reviewService = reviewService;
        this.organizations = organizations;
        this.accounts = accounts;
        this.auth = auth;
        this.audit = audit;
    }

    @Transactional
    public void suspendOrganization(AuthUser actor, UUID organizationId, String reason) {
        requireSuperAdmin(actor);
        String name = organizations.suspend(organizationId);
        record(actor, Action.ORGANIZATION_SUSPENDED, TargetType.ORGANIZATION, organizationId, name, reason);
    }

    @Transactional
    public void reactivateOrganization(AuthUser actor, UUID organizationId, String reason) {
        requireSuperAdmin(actor);
        String name = organizations.reactivate(organizationId);
        record(actor, Action.ORGANIZATION_REACTIVATED, TargetType.ORGANIZATION, organizationId, name, reason);
    }

    @Transactional
    public void blockAccount(AuthUser actor, UUID userId, String reason) {
        requireSuperAdmin(actor);
        PlatformAccounts.Account account = notSelf(actor, userId);
        // Un membre de l'équipe se retire d'abord de l'équipe : on ne bloque pas un collègue par mégarde.
        if (account.role() != PlatformRole.USER) throw ApiException.conflict("PLATFORM_STAFF", "error.platform.staff");
        accounts.block(userId);
        record(actor, Action.ACCOUNT_BLOCKED, TargetType.ACCOUNT, userId, account.email(), reason);
    }

    @Transactional
    public void unblockAccount(AuthUser actor, UUID userId, String reason) {
        requireSuperAdmin(actor);
        PlatformAccounts.Account account = accounts.get(userId);
        accounts.unblock(userId);
        record(actor, Action.ACCOUNT_UNBLOCKED, TargetType.ACCOUNT, userId, account.email(), reason);
    }

    @Transactional
    public void sendPasswordReset(AuthUser actor, UUID userId) {
        PlatformAccounts.Account account = accounts.get(userId);
        if (!auth.sendPasswordResetFor(userId)) throw ApiException.conflict("ACCOUNT_BLOCKED", "error.platform.blocked");
        record(actor, Action.PASSWORD_RESET_SENT, TargetType.ACCOUNT, userId, account.email(), null);
    }

    @Transactional
    public void sendVerification(AuthUser actor, UUID userId) {
        PlatformAccounts.Account account = accounts.get(userId);
        if (!auth.sendVerificationFor(userId)) throw ApiException.conflict("NOTHING_TO_VERIFY", "error.platform.nothingToVerify");
        record(actor, Action.VERIFICATION_SENT, TargetType.ACCOUNT, userId, account.email(), null);
    }

    @Transactional
    public void setPlatformRole(AuthUser actor, UUID userId, PlatformRole role, String reason) {
        requireSuperAdmin(actor);
        PlatformAccounts.Account account = notSelf(actor, userId);
        if (account.role() == role) return;
        accounts.setRole(userId, role);
        String detail = role.name() + (reason == null || reason.isBlank() ? "" : " · " + reason.trim());
        record(actor, Action.ROLE_CHANGED, TargetType.ACCOUNT, userId, account.email(), detail);
    }

    /**
     * Modération des coachs (étape 45) : toute l'équipe de la plateforme, avec un motif au journal.
     * Sans transaction ici : la modification se fait dans l'espace du coach (sa propre transaction).
     */
    public void setCoachProfileHidden(AuthUser actor, UUID profileId, boolean hidden, String reason) {
        String slug = coaches.setProfileHidden(profileId, hidden);
        record(actor, hidden ? Action.COACH_PROFILE_HIDDEN : Action.COACH_PROFILE_SHOWN, TargetType.COACH_PROFILE, profileId, slug, reason);
    }

    /** Coach à la une (étape 51) : choisi par l'équipe, jusqu'à une date ; null le retire. */
    public void setCoachProfileFeatured(AuthUser actor, UUID profileId, java.time.Instant until, String reason) {
        String slug = coaches.setProfileFeatured(profileId, until);
        String detail = (until == null ? "" : until.toString()) + (reason == null || reason.isBlank() ? "" : (until == null ? "" : " · ") + reason.trim());
        record(actor, until == null ? Action.COACH_UNFEATURED : Action.COACH_FEATURED, TargetType.COACH_PROFILE, profileId, slug, detail);
    }

    public void setOfferHidden(AuthUser actor, UUID offerId, boolean hidden, String reason) {
        String title = coaches.setOfferHidden(offerId, hidden);
        record(actor, hidden ? Action.OFFER_HIDDEN : Action.OFFER_SHOWN, TargetType.OFFER, offerId, title, reason);
    }

    @Transactional
    public void setReviewHidden(AuthUser actor, UUID reviewId, boolean hidden, String reason) {
        String label = reviewService.setHidden(reviewId, hidden);
        record(actor, hidden ? Action.REVIEW_HIDDEN : Action.REVIEW_SHOWN, TargetType.REVIEW, reviewId, label, reason);
    }

    private PlatformAccounts.Account notSelf(AuthUser actor, UUID userId) {
        if (actor.id().equals(userId)) throw ApiException.forbidden("error.platform.self");
        return accounts.get(userId);
    }

    private static void requireSuperAdmin(AuthUser actor) {
        if (!actor.isSuperAdmin()) throw ApiException.forbidden("error.platform.superAdminOnly");
    }

    private void record(AuthUser actor, Action action, TargetType type, UUID targetId, String label, String detail) {
        String clean = detail == null || detail.isBlank() ? null : detail.trim();
        audit.save(new PlatformAuditEntry(actor.id(), action, type, targetId, label, clean));
    }
}
