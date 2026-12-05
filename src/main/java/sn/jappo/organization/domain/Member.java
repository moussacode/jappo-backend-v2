package sn.jappo.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;
import sn.jappo.shared.security.MemberRole;

/**
 * Une personne dans une structure, avec un rôle unique. C'est la seule façon de désigner
 * une personne dans les modules. Un membre retiré reste référencé par ce qu'il a produit.
 */
@Entity
@Table(name = "member")
public class Member extends TenantEntity {

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MemberRole role;

    @Column(name = "joined_at", nullable = false)
    private Instant joinedAt;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected Member() {
    }

    public Member(UUID userId, MemberRole role, Instant joinedAt) {
        this.userId = userId;
        this.role = role;
        this.joinedAt = joinedAt;
    }

    public boolean isActive() {
        return removedAt == null;
    }

    public void changeRole(MemberRole role) {
        this.role = role;
    }

    public void remove(Instant at) {
        this.removedAt = at;
    }

    /** Ré-adhésion d'une personne retirée (nouvelle invitation acceptée). */
    public void rejoin(MemberRole role, Instant at) {
        this.role = role;
        this.removedAt = null;
        this.joinedAt = at;
    }

    public UUID getUserId() { return userId; }
    public MemberRole getRole() { return role; }
    public Instant getJoinedAt() { return joinedAt; }
    public Instant getRemovedAt() { return removedAt; }
}
