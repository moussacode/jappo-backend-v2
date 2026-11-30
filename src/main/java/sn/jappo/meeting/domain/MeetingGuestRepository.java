package sn.jappo.meeting.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MeetingGuestRepository extends JpaRepository<MeetingGuest, UUID> {

    List<MeetingGuest> findAllByMeetingIdOrderByCreatedAt(UUID meetingId);

    List<MeetingGuest> findAllByMeetingIdIn(Collection<UUID> meetingIds);

    Optional<MeetingGuest> findByInviteHash(String inviteHash);

    long countByMeetingIdAndStatus(UUID meetingId, MeetingGuest.Status status);
}
