package sn.jappo.meeting.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface MeetingRepository extends JpaRepository<Meeting, UUID> {

    /** Séances qui se terminent après {@code from} et commencent avant {@code to}, par date. */
    @Query("""
            select distinct m from Meeting m left join m.participants p
            where (:all = true or m.hostMemberId = :memberId or p.memberId = :memberId)
              and m.startsAt < :to
              and m.startsAt > :earliestStart
              and (:cohortId is null or m.cohortId = :cohortId)
              and (:enrollmentId is null or m.enrollmentId = :enrollmentId)
            order by m.startsAt
            """)
    List<Meeting> search(boolean all, UUID memberId, Instant earliestStart, Instant to, UUID cohortId, UUID enrollmentId);

    List<Meeting> findAllByCohortActivityIdInAndCancelledAtIsNull(Collection<UUID> cohortActivityIds);
}
