package sn.jappo.notification.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Dépôts du module Notifications. */
public final class NotificationRepositories {

    private NotificationRepositories() {
    }

    /** Filtré par la structure active (@TenantId). */
    public interface NotificationRepository extends JpaRepository<Notification, UUID> {
        List<Notification> findAllByRecipientMemberIdOrderByCreatedAtDesc(UUID recipientMemberId, Limit limit);

        List<Notification> findAllByRecipientMemberIdAndCreatedAtBeforeOrderByCreatedAtDesc(UUID recipientMemberId, Instant before, Limit limit);

        List<Notification> findAllByRecipientMemberIdAndReadAtIsNullOrderByCreatedAtDesc(UUID recipientMemberId, Limit limit);

        long countByRecipientMemberIdAndReadAtIsNull(UUID recipientMemberId);

        @Modifying
        @Query("update Notification n set n.readAt = :at where n.recipientMemberId = :memberId and n.readAt is null")
        int markAllRead(UUID memberId, Instant at);

        /** Emails à envoyer maintenant (tâche d'envoi). */
        List<Notification> findAllByEmailedAtIsNullAndEmailDueAtLessThanEqualOrderByCreatedAt(Instant now, Limit limit);

        /** Prochain envoi groupé déjà prévu pour ce membre et ce type (pour y joindre le nouveau). */
        Optional<Notification> findFirstByRecipientMemberIdAndTypeAndEmailedAtIsNullAndEmailDueAtAfterOrderByEmailDueAt(
                UUID recipientMemberId, String type, Instant after);
    }

    /** Préférences : propres au compte, pas à une structure. */
    public interface PreferenceRepository extends JpaRepository<NotificationPreference, UUID> {
        List<NotificationPreference> findAllByUserId(UUID userId);

        List<NotificationPreference> findAllByUserIdInAndType(Collection<UUID> userIds, String type);
    }
}
