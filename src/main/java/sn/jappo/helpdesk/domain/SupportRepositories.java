package sn.jappo.helpdesk.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Dépôts du support. Les listes se lisent dans helpdesk.read. */
public final class SupportRepositories {

    private SupportRepositories() {
    }

    public interface SupportRequestRepository extends JpaRepository<SupportRequest, UUID> {
        long countByRequesterIdAndStatusNot(UUID requesterId, SupportRequest.Status status);
    }

    public interface SupportMessageRepository extends JpaRepository<SupportMessage, UUID> {
    }
}
