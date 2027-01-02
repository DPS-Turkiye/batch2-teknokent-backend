package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.MeetingTodo;

public interface MeetingTodoRepository extends JpaRepository<MeetingTodo, UUID> {

	List<MeetingTodo> findByMeetingIdOrderByDisplayOrderAsc(UUID meetingId);

	Optional<MeetingTodo> findByIdAndMeetingId(UUID id, UUID meetingId);

	long countByMeetingId(UUID meetingId);

	/**
	 * The to-dos from mentors, typed by them or suggested by the report of a meeting with them, of these teams or of
	 * meetings on a request made in these programs. A report hidden for lack of consent takes its to-dos with it, in
	 * every copy of the session, as RecordingConsentService#isHidden does for the participants.
	 *
	 * <p>shortcut: a copy whose link spells the same room differently is missed when it also has another creator and
	 * mentor; read the copies from MeetingRooms if that ever happens.
	 */
	@Query("""
			select todo from MeetingTodo todo
			join fetch todo.meeting meeting
			left join fetch meeting.mentorshipRequest request
			where meeting.mentor is not null
			and (meeting.organization.id in :organizationIds or request.program.id in :programIds)
			and (todo.source = com.dps.teknokent.domain.MeetingTodoSource.MANUAL
				and todo.createdBy = meeting.mentor
				or todo.source = com.dps.teknokent.domain.MeetingTodoSource.AI
				and not exists (select 1 from Meeting mate
					where (mate.recordingWithdrawnAt is not null or mate.recordingBlockedAt is not null)
					and (mate = meeting or mate.scheduledAt = meeting.scheduledAt
						and (mate.createdBy = meeting.createdBy or mate.mentor = meeting.mentor
							or mate.meetLink = meeting.meetLink))))""")
	List<MeetingTodo> findMentorTodosOfTeamsOrPrograms(
			@Param("organizationIds") Collection<UUID> organizationIds,
			@Param("programIds") Collection<UUID> programIds);
}
