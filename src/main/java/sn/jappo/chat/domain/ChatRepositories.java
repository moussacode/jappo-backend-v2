package sn.jappo.chat.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class ChatRepositories {

    private ChatRepositories() {
    }

    public interface ChannelRepository extends JpaRepository<Channel, UUID> {
        List<Channel> findAllByKindAndCohortIdIn(Channel.Kind kind, Collection<UUID> cohortIds);

        List<Channel> findAllByKindAndProjectIdIn(Channel.Kind kind, Collection<UUID> projectIds);

        List<Channel> findAllByKindAndArchivedAtIsNull(Channel.Kind kind);

        @Query("select c from Channel c join c.participants p where c.kind = sn.jappo.chat.domain.Channel.Kind.DIRECT and p.memberId = :memberId")
        List<Channel> findDirects(UUID memberId);

        @Query("""
                select c from Channel c join c.participants a join c.participants b
                where c.kind = sn.jappo.chat.domain.Channel.Kind.DIRECT and a.memberId = :one and b.memberId = :other
                """)
        Optional<Channel> findDirect(UUID one, UUID other);
    }

    public interface MessageRepository extends JpaRepository<Message, UUID> {
        /** Les plus récents d'abord, avant un instant donné (page suivante en remontant). */
        List<Message> findAllByChannelIdAndCreatedAtBeforeOrderByCreatedAtDesc(UUID channelId, Instant before, Limit limit);

        Optional<Message> findByAuthorMemberIdAndClientKey(UUID authorMemberId, String clientKey);

        /** Fichiers et ressources partagés dans un canal, les plus récents d'abord. */
        @Query("""
                select m from Message m where m.channelId = :channelId and m.deletedAt is null
                  and (m.fileId is not null or m.resourceId is not null)
                order by m.createdAt desc
                """)
        List<Message> findShared(UUID channelId, Limit limit);

        /** Non lus par canal : messages des autres, après la dernière lecture (aucune lecture : tous). */
        @Query("""
                select m.channelId, count(m) from Message m
                where m.channelId in :channelIds and m.deletedAt is null and m.authorMemberId <> :memberId
                  and m.createdAt > coalesce((select r.lastReadAt from Channel c join c.reads r
                                              where c.id = m.channelId and r.memberId = :memberId), :epoch)
                group by m.channelId
                """)
        List<Object[]> unread(Collection<UUID> channelIds, UUID memberId, Instant epoch);

        /** Le dernier message de chaque canal (aperçu de la liste). */
        @Query("""
                select m from Message m where m.channelId in :channelIds and m.createdAt =
                  (select max(x.createdAt) from Message x where x.channelId = m.channelId)
                """)
        List<Message> lastOf(Collection<UUID> channelIds);
    }
}
