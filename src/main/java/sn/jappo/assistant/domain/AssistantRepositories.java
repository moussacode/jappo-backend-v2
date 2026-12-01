package sn.jappo.assistant.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public final class AssistantRepositories {

    private AssistantRepositories() {
    }

    public interface ConversationRepository extends JpaRepository<AiConversation, UUID> {
        List<AiConversation> findAllByMemberIdOrderByLastMessageAtDesc(UUID memberId, Limit limit);
    }

    public interface MessageRepository extends JpaRepository<AiMessage, UUID> {
        List<AiMessage> findAllByConversationIdOrderByCreatedAt(UUID conversationId);
    }

    public interface PendingActionRepository extends JpaRepository<AiPendingAction, UUID> {
        List<AiPendingAction> findAllByMessageIdInOrderByCreatedAt(Collection<UUID> messageIds);
    }
}
