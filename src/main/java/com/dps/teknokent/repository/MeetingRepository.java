package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;

import jakarta.persistence.LockModeType;

public interface MeetingRepository extends JpaRepository<Meeting, UUID> {

	// The request is read for every meeting to tell which program it was held in (ProgramActivity).
	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findAllByOrderByScheduledAtDesc();

	// The next three: MeetingResponse reads each meeting's request, one select each otherwise.
	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findByOrganizationIdOrderByScheduledAtDesc(UUID organizationId);

	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findByMentorIdOrderByScheduledAtDesc(UUID mentorId);

	@EntityGraph(attributePaths = "mentorshipRequest")
	List<Meeting> findByMentorIdAndOrganizationIdOrderByScheduledAtDesc(UUID mentorId, UUID organizationId);

	long countByOrganizationIdAndStatusAndScheduledAtAfter(UUID organizationId, MeetingStatus status,
			Instant threshold);

	/**
	 * The request's meeting unless it was cancelled: a cancelled meeting stays on record and the request may be booked
	 * again, and {@code uq_meeting_mentorship_request} keeps only one that is not cancelled.
	 */
	@Query("select m from Meeting m where m.mentorshipRequest.id = :requestId"
			+ " and m.status <> com.dps.teknokent.domain.MeetingStatus.CANCELLED")
	Optional<Meeting> findLiveByMentorshipRequestId(@Param("requestId") UUID mentorshipRequestId);

	boolean existsByMentorshipRequestIdAndStatusNot(UUID mentorshipRequestId, MeetingStatus status);

	boolean existsByMentorshipRequestIsNullAndMentorIdAndOrganizationIdAndStatusNot(UUID mentorId,
			UUID organizationId, MeetingStatus status);

	List<Meeting> findByMentorshipRequestIdIn(Collection<UUID> mentorshipRequestIds);

	/** The meetings booked on requests the user mentors, in [from, to): the peer-mentor reports' calendar. */
	List<Meeting> findByMentorshipRequest_Mentor_IdAndScheduledAtGreaterThanEqualAndScheduledAtLessThanOrderByScheduledAtAsc(
			UUID mentorId, Instant from, Instant to);

	/** Every meeting between one mentor and one mentee, oldest first (meeting numbers, the previous meeting). */
	List<Meeting> findByMentorshipRequest_Mentor_IdAndMentorshipRequest_Requester_IdOrderByScheduledAtAsc(
			UUID mentorId, UUID requesterId);

	boolean existsByMentorIdAndScheduledAtAndStatus(UUID mentorId, Instant scheduledAt, MeetingStatus status);

	boolean existsByIdAndOrganizationId(UUID id, UUID organizationId);

	/** Whether the startup holds an instant booking with the mentor that has not started yet. */
	boolean existsByMentorIdAndOrganizationIdAndInstantBookingTrueAndStatusAndScheduledAtAfter(UUID mentorId,
			UUID organizationId, MeetingStatus status, Instant after);

	List<Meeting> findByMeetLinkAndScheduledAt(String meetLink, Instant scheduledAt);

	List<Meeting> findByMentorIdAndScheduledAt(UUID mentorId, Instant scheduledAt);

	List<Meeting> findByMentorIdInAndStatusAndScheduledAtBetween(
			Collection<UUID> mentorIds, MeetingStatus status, Instant from, Instant to);

	/** The mentor's meeting with the team at that start, unless it was cancelled. */
	Optional<Meeting> findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(
			UUID mentorId, UUID organizationId, Instant scheduledAt, MeetingStatus status);

	boolean existsByMentorIdAndScheduledAtAndReminderSentAtIsNotNull(UUID mentorId, Instant scheduledAt);

	boolean existsByOrganizationIdAndScheduledAtAndReminderSentAtIsNotNull(UUID organizationId, Instant scheduledAt);

	boolean existsByMentorIdAndScheduledAtAndDayReminderSentAtIsNotNull(UUID mentorId, Instant scheduledAt);

	boolean existsByOrganizationIdAndScheduledAtAndDayReminderSentAtIsNotNull(UUID organizationId,
			Instant scheduledAt);

	/** Every copy of the session a mentor planned for that start, on all the mentors' calendars. */
	List<Meeting> findByCreatedByIdAndScheduledAt(UUID createdById, Instant scheduledAt);

	/** The session of one host: what they planned, or were booked for, at that start. */
	@Query("""
			select m from Meeting m left join m.mentor mentor left join m.createdBy creator
			where m.scheduledAt = :startsAt and coalesce(creator.id, mentor.id) = :hostId""")
	List<Meeting> findSession(@Param("hostId") UUID hostId, @Param("startsAt") Instant startsAt);

	/** A team's own meetings, without a mentor, at that start. */
	List<Meeting> findByOrganizationIdAndMentorIsNullAndScheduledAt(UUID organizationId, Instant scheduledAt);

	List<Meeting> findByMeetLinkContainingIgnoreCase(String meetLinkFragment);

	List<Meeting> findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus status, String meetLinkFragment);

	List<Meeting> findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant until);

	List<Meeting> findByTranscribeRequestedTrueAndBotDispatchedAtIsNotNullAndStatus(MeetingStatus status);

	/** Cancelled meetings whose bot had already been sent, cancelled since {@code since}: the bots to call back. */
	List<Meeting> findByStatusAndBotDispatchedAtIsNotNullAndCancelledAtAfter(MeetingStatus status, Instant since);

	/**
	 * Cancels one meeting if it is still scheduled and has not started; 0 when it was cancelled, held or started
	 * meanwhile, so a second click or a race changes nothing and tells no one twice.
	 */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Meeting m set m.status = com.dps.teknokent.domain.MeetingStatus.CANCELLED,
			m.cancelledAt = :at, m.cancelledBy = :by, m.cancelCategory = :category, m.cancelNote = :note,
			m.cancelledLate = case when m.scheduledAt < :lateBefore then true else false end, m.updatedAt = :at
			where m.id = :id and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED
			and m.scheduledAt > :at""")
	int cancelIfUpcoming(@Param("id") UUID id, @Param("by") AppUser by,
			@Param("category") MeetingCancelCategory category, @Param("note") @Nullable String note,
			@Param("at") Instant at, @Param("lateBefore") Instant lateBefore);

	/** A start at which a mentor holds a meeting. */
	interface MentorStart {
		UUID getMentorId();

		Instant getScheduledAt();
	}

	/**
	 * Each start in [from, to) at which the mentors hold a meeting that is not cancelled, once: the copies of one
	 * session share their start and count as one meeting.
	 */
	@Query("""
			select distinct m.mentor.id as mentorId, m.scheduledAt as scheduledAt from Meeting m
			where m.mentor.id in :mentorIds and m.status <> com.dps.teknokent.domain.MeetingStatus.CANCELLED
			and m.scheduledAt >= :from and m.scheduledAt < :to""")
	List<MentorStart> findMentorStarts(@Param("mentorIds") Collection<UUID> mentorIds, @Param("from") Instant from,
			@Param("to") Instant to);

	/** An upcoming meeting that has no link yet. */
	interface MissingLink {
		UUID getId();

		/** Whose session it is: the mentor who planned it, or the one it is booked with; null for a team's own. */
		@Nullable
		UUID getHostId();

		UUID getOrganizationId();

		@Nullable
		String getAgenda();

		Instant getScheduledAt();
	}

	/**
	 * Planned meetings not asked for in person, made before {@code madeBefore}: those with a mentor first, so a team's
	 * calendar import never holds them up, and the soonest first.
	 */
	@Query("""
			select m.id as id, coalesce(creator.id, mentor.id) as hostId, m.organization.id as organizationId,
			m.agenda as agenda, m.scheduledAt as scheduledAt
			from Meeting m left join m.mentor mentor left join m.createdBy creator left join m.mentorshipRequest r
			where m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED
			and m.scheduledAt > :now and m.createdAt <= :madeBefore
			and (m.meetLink is null or m.meetLink = '')
			and (r is null or r.meetingMode <> com.dps.teknokent.domain.MeetingMode.IN_PERSON)
			order by case when mentor.id is null then 1 else 0 end, m.scheduledAt, m.id
			""")
	List<MissingLink> findUpcomingWithoutLink(
			@Param("now") Instant now, @Param("madeBefore") Instant madeBefore, Limit limit);

	/** Never replaces a link someone entered meanwhile. */
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.meetLink = :link, m.updatedAt = :at
			where m.id in :ids and (m.meetLink is null or m.meetLink = '')
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int setMissingLink(@Param("ids") Collection<UUID> ids, @Param("link") String link, @Param("at") Instant at);

	/** The links these meetings have in the database now, which a meeting read earlier may not show yet. */
	@Query("""
			select m.meetLink from Meeting m
			where m.id in :ids and m.meetLink is not null and m.meetLink <> ''
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	List<String> findLinks(@Param("ids") Collection<UUID> ids);

	// Guarded updates: the dispatcher calls Vexa with no transaction open, so the rows may have changed meanwhile.
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.botDispatchedAt = :at, m.updatedAt = :at
			where m.id in :ids and m.botDispatchedAt is null
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int markBotDispatched(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	/** A bot sent again to a room it left early; it is judged again only after its join grace. */
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.botDispatchedAt = :at, m.updatedAt = :at
			where m.id in :ids and m.botDispatchedAt is not null
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int markBotResent(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	/** A send that never produced a bot goes back to the dispatcher, which sends again while the slot lasts. */
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.botDispatchedAt = null, m.updatedAt = :at
			where m.id in :ids and m.botDispatchedAt is not null
			and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED""")
	int clearBotDispatched(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	// The dispatcher sends bots a few minutes early; a link that is already over then says nothing about this meeting.
	@Transactional
	@Modifying
	@Query("""
			update Meeting m set m.botDispatchedAt = :at, m.updatedAt = :at,
			m.status = com.dps.teknokent.domain.MeetingStatus.COMPLETED
			where m.id in :ids and m.status = com.dps.teknokent.domain.MeetingStatus.SCHEDULED
			and m.scheduledAt <= :at""")
	int markEndedAtProvider(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	List<Meeting> findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant to);

	/**
	 * Takes PostgreSQL's transaction-level advisory lock {@code key}, waiting while another transaction holds it; it is
	 * let go when the transaction ends. Always 1.
	 */
	@Query(value = "SELECT COUNT(*) FROM (SELECT pg_advisory_xact_lock(:key)) AS taken", nativeQuery = true)
	long lockRecordedBookings(@Param("key") long key);

	/** With each meeting's request and mentor: every caller reads the mentor's name, one select each otherwise. */
	@EntityGraph(attributePaths = { "mentorshipRequest", "mentor" })
	List<Meeting> findByOrganizationIdInOrderByScheduledAtDesc(Collection<UUID> organizationIds);

	/** Meetings of any status starting in [from, until). */
	@EntityGraph(attributePaths = { "mentorshipRequest", "mentor" })
	List<Meeting> findByOrganizationIdInAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
			Collection<UUID> organizationIds, Instant from, Instant until);

	List<Meeting> findByStatusAndReminderSentAtIsNullAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant until);

	List<Meeting> findByStatusAndDayReminderSentAtIsNullAndScheduledAtBetween(
			MeetingStatus status, Instant from, Instant until);

	/** A mentor's sessions confirmed as held, for their achievement badges. */
	List<Meeting> findByMentorIdAndHeldConfirmedAtIsNotNull(UUID mentorId);

	@Query("select distinct m.mentor.id from Meeting m where m.heldConfirmedAt is not null and m.mentor is not null")
	List<UUID> findMentorIdsWithHeldMeetings();

	/** For good: a second withdrawal keeps the first moment. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Meeting m set m.recordingWithdrawnAt = :at
			where m.id in :ids and m.recordingWithdrawnAt is null""")
	int markRecordingWithdrawn(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	/** Meetings that had not begun and had no bot are left out: nothing can have been heard of them. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Meeting m set m.recordingBlockedAt = :at
			where m.id in :ids and m.recordingBlockedAt is null
			and (m.botDispatchedAt is not null or m.scheduledAt <= :at)""")
	int markRecordingBlocked(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update Meeting m set m.recordingBlockedAt = null where m.id in :ids and m.recordingBlockedAt is not null")
	int clearRecordingBlocked(@Param("ids") Collection<UUID> ids);

	boolean existsByRecordingWithdrawnAtAfter(Instant since);

	/** In id order, so two transactions locking the same session wait for each other instead of deadlocking. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Meeting m where m.id in :ids order by m.id")
	List<Meeting> lockByIds(@Param("ids") Collection<UUID> ids);
}
