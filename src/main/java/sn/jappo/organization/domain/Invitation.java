package sn.jappo.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;
import sn.jappo.shared.security.MemberRole;

/**
 * Le seul mécanisme d'entrée dans une structure : nominatif (email + rôle), jeton haché,
 * expiration. Statut calculé : acceptée, annulée, expirée ou en attente.
 * Pour un entrepreneur, la cohorte et le projet proposés seront utilisés par le module
 * des cohortes (création du projet et de sa participation à l'acceptation).
 */
@Entity
@Table(name = "invitation")
public class Invitation extends TenantEntity {

    public enum Status { PENDING, EXPIRED, ACCEPTED, REVOKED }

    @Column(nullable = false, length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MemberRole role;

    @Column(name = "cohort_id")
    private UUID cohortId;

    @Column(name = "project_id")
    private UUID projectId;

    @Column(name = "proposed_project_name", length = 150)
    private String proposedProjectName;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "invited_by_member_id", nullable = false)
    private UUID invitedByMemberId;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "accepted_member_id")
    private UUID acceptedMemberId;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected Invitation() {
    }

    public Invitation(String email, MemberRole role, String proposedProjectName, UUID invitedByMemberId,
                      String tokenHash, Instant expiresAt) {
        this(email, role, null, proposedProjectName, invitedByMemberId, tokenHash, expiresAt);
    }

    /** Entrepreneur invité dans une cohorte : son projet et sa participation seront créés à l'acceptation. */
    public Invitation(String email, MemberRole role, UUID cohortId, String proposedProjectName, UUID invitedByMemberId,
                      String tokenHash, Instant expiresAt) {
        this.email = UserAccount.normalizeEmail(email);
        this.role = role;
        this.cohortId = role == MemberRole.PARTICIPANT ? cohortId : null;
        this.proposedProjectName = role == MemberRole.PARTICIPANT ? proposedProjectName : null;
        this.invitedByMemberId = invitedByMemberId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    /** Co-porteur invité à rejoindre un projet existant (entrepreneur de la structure, ou nouveau). */
    public static Invitation coHolder(String email, UUID projectId, UUID invitedByMemberId, String tokenHash, Instant expiresAt) {
        Invitation invitation = new Invitation(email, MemberRole.PARTICIPANT, null, null, invitedByMemberId, tokenHash, expiresAt);
        invitation.projectId = projectId;
        return invitation;
    }

    public Status status(Instant now) {
        if (acceptedAt != null) return Status.ACCEPTED;
        if (revokedAt != null) return Status.REVOKED;
        return now.isBefore(expiresAt) ? Status.PENDING : Status.EXPIRED;
    }

    public boolean isOpen() {
        return acceptedAt == null && revokedAt == null;
    }

    /** « Renvoyer » : nouveau jeton, nouvelle échéance, même invitation. */
    public void renew(String tokenHash, Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public void accept(UUID memberId, Instant at) {
        this.acceptedAt = at;
        this.acceptedMemberId = memberId;
    }

    public void revoke(Instant at) {
        this.revokedAt = at;
    }

    public String getEmail() { return email; }
    public MemberRole getRole() { return role; }
    public UUID getCohortId() { return cohortId; }
    public UUID getProjectId() { return projectId; }
    public String getProposedProjectName() { return proposedProjectName; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getInvitedByMemberId() { return invitedByMemberId; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
