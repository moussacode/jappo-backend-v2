package sn.jappo.assistant.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
