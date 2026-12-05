package sn.jappo.organization.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import sn.jappo.shared.security.MemberRole;

/** Dépôts du module Structure. Member et Invitation sont filtrés par la structure active. */
public final class OrganizationRepositories {

    private OrganizationRepositories() {
    }

    public interface OrganizationRepository extends JpaRepository<Organization, UUID> {
        boolean existsBySlug(String slug);

        Optional<Organization> findBySlug(String slug);
    }

    public interface MemberRepository extends JpaRepository<Member, UUID> {
        /** Dans la structure active (filtre @TenantId). */
        Optional<Member> findByUserId(UUID userId);

        long countByRoleAndRemovedAtIsNull(MemberRole role);

        List<Member> findAllByRoleAndRemovedAtIsNull(MemberRole role);

        /**
         * Liste paginée avec filtres. Les membres sont joints à leur compte pour le nom et l'email
         * (user_account est global ; le filtre de structure porte sur Member).
         */
        @Query("""
                select m from Member m, sn.jappo.auth.domain.UserAccount u
                where u.id = m.userId
                  and m.removedAt is null
                  and m.role in :roles
                  and (:q is null or lower(concat(u.firstName, ' ', u.lastName, ' ', u.email)) like :q)
                """)
        Page<Member> search(Collection<MemberRole> roles, String q, Pageable pageable);

        /** Toutes les adhésions d'une personne : à appeler sous SystemScope uniquement. */
        List<Member> findAllByUserIdAndRemovedAtIsNull(UUID userId);
    }

    public interface InvitationRepository extends JpaRepository<Invitation, UUID> {
        Optional<Invitation> findByTokenHash(String tokenHash);

        @Query("""
                select i from Invitation i
                where i.acceptedAt is null and i.revokedAt is null and i.email = :email
                """)
        Optional<Invitation> findOpenByEmail(String email);

        @Query("""
                select i from Invitation i
                where i.acceptedAt is null and i.revokedAt is null and i.projectId = :projectId
                order by i.createdAt
                """)
        List<Invitation> findOpenByProject(UUID projectId);

        @Query("""
                select i from Invitation i
                where (:open = false or (i.acceptedAt is null and i.revokedAt is null))
                  and (:invitedBy is null or i.invitedByMemberId = :invitedBy)
                  and (:cohortId is null or i.cohortId = :cohortId)
                """)
        Page<Invitation> search(boolean open, UUID invitedBy, UUID cohortId, Pageable pageable);
    }
}
