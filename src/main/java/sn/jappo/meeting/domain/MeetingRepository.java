package sn.jappo.meeting.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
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

    /** Séances ouvertes à toute une cohorte, ou à l'équipe d'un projet (audience calculée). */
    @Query("""
            select m from Meeting m
            where m.startsAt < :to and m.startsAt > :earliestStart
              and ((m.audience = sn.jappo.meeting.domain.Meeting.Audience.COHORT and m.cohortId in :cohortIds)
                or (m.audience = sn.jappo.meeting.domain.Meeting.Audience.PROJECT and m.enrollmentId in :enrollmentIds))
            order by m.startsAt
            """)
    List<Meeting> openTo(Collection<UUID> cohortIds, Collection<UUID> enrollmentIds, Instant earliestStart, Instant to);

    Optional<Meeting> findByJoinCode(String joinCode);

    List<Meeting> findAllByCohortActivityIdInAndCancelledAtIsNull(Collection<UUID> cohortActivityIds);
}
