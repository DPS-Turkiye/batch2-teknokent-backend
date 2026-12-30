package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.MentorshipRequest;

import jakarta.persistence.LockModeType;

public interface MentorshipRequestRepository extends JpaRepository<MentorshipRequest, UUID> {

	List<MentorshipRequest> findByStatusInOrderByCreatedAtDesc(Collection<MentorshipRequestStatus> statuses);

	List<MentorshipRequest> findByRequesterIdOrderByCreatedAtDesc(UUID requesterId);

	/** The requests made in these programs between two moments, with the team and mentor a report names. */
	@EntityGraph(attributePaths = { "organization", "mentor", "program" })
	List<MentorshipRequest> findByProgramIdInAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAsc(
			Collection<UUID> programIds, Instant from, Instant until);

	List<MentorshipRequest> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

	List<MentorshipRequest> findByMentorIdOrderByCreatedAtDesc(UUID mentorId);

	/**
	 * Locks the request's row until the transaction ends, so a decision and a meeting booked on the same request
	 * at the same moment run one after the other. Call it before the request is first read in the transaction, so
	 * the read that follows sees the other side's committed change.
	 * Whatever saves a request takes it: the save writes every column, so one that read an older status would
	 * reopen a request closed meanwhile.
	 */
	@Query(value = "SELECT id FROM mentorship_request WHERE id = :id FOR UPDATE", nativeQuery = true)
	Optional<UUID> lockById(@Param("id") UUID id);

	/** The same lock on every accepted or unanswered request between a mentor and a team. */
	@Query(value = """
			SELECT 1 FROM mentorship_request
			WHERE mentor_id = :mentorId AND organization_id = :organizationId
			AND status IN ('ACCEPTED', 'PENDING', 'MORE_INFO_REQUESTED', 'COUNTER_PROPOSED')
			FOR UPDATE
			""", nativeQuery = true)
	List<Integer> lockLive(@Param("mentorId") UUID mentorId, @Param("organizationId") UUID organizationId);

	/** The same lock on the requests of these meetings, taken before the meetings change: always request first. */
	@Query(value = """
			SELECT 1 FROM mentorship_request
			WHERE id IN (SELECT mentorship_request_id FROM meeting WHERE id IN (:meetingIds))
			ORDER BY id
			FOR UPDATE
			""", nativeQuery = true)
	List<Integer> lockByMeetings(@Param("meetingIds") Collection<UUID> meetingIds);

	/**
	 * The accepted requests of these meetings that nobody has used for anything else: no message, task, file, planned
	 * session count, or meeting between the two that is not one of these or cancelled.
	 */
	@Query("""
			select r from MentorshipRequest r
			where r.status = com.dps.teknokent.domain.MentorshipRequestStatus.ACCEPTED
			and r.plannedSessionCount is null
			and r.id in (select m.mentorshipRequest.id from Meeting m where m.id in :meetingIds)
			and not exists (select 1 from MentorshipRequestMessage message where message.request = r)
			and not exists (select 1 from ActionItem task where task.mentorshipRequest = r)
			and not exists (
				select 1 from ActionItem task join task.meeting m where m.mentorshipRequest = r)
			and not exists (
				select 1 from DocumentRequestUpload upload join upload.item item where item.mentorshipRequest = r)
			and not exists (
				select 1 from DocumentRequestUpload upload join upload.item item join item.meeting m
				where m.mentorshipRequest = r)
			and not exists (
				select 1 from StoredDocument file, Meeting m where m.id = file.meetingId and m.mentorshipRequest = r)
			and not exists (
				select 1 from Meeting other
				where other.id not in :meetingIds
				and other.status <> com.dps.teknokent.domain.MeetingStatus.CANCELLED
				and (other.mentorshipRequest = r or (other.mentorshipRequest is null
					and other.mentor = r.mentor and other.organization = r.organization)))
			""")
	List<MentorshipRequest> findUnusedAcceptedByMeetings(@Param("meetingIds") Collection<UUID> meetingIds);

	/**
	 * The requests sent to a mentor from inside one program that are in one of {@code statuses}, newest first.
	 * The rows are locked until the transaction ends, and a row whose status changed while this waited for the
	 * lock is left out, so an answer given at the same moment is not overwritten.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select r from MentorshipRequest r
			where r.mentor.id = :mentorId and r.program.id = :programId and r.status in :statuses
			order by r.createdAt desc
			""")
	List<MentorshipRequest> findByMentorAndProgramForUpdate(
			@Param("mentorId") UUID mentorId,
			@Param("programId") UUID programId,
			@Param("statuses") Collection<MentorshipRequestStatus> statuses);

	/** Open conversations where the other side wrote in (since, until] and the mentor neither read nor was mailed. */
	@Query("""
			select r.id from MentorshipRequest r
			where (r.status in :statuses or r.acceptedAt is not null) and exists (
				select 1 from MentorshipRequestMessage m
				where m.request = r and m.author <> r.mentor
				and m.createdAt > :since and m.createdAt <= :until
				and (r.mentorReadAt is null or m.createdAt > r.mentorReadAt)
				and (r.mentorMailedAt is null or m.createdAt > r.mentorMailedAt))
			""")
	List<UUID> findIdsWithMessagesUnreadByMentor(
			@Param("statuses") Collection<MentorshipRequestStatus> statuses,
			@Param("since") Instant since,
			@Param("until") Instant until);

	// The claims are bulk updates so that they neither touch updated_at nor are won by two runs at once.
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update MentorshipRequest r set r.mentorMailedAt = :at
			where r.id = :id and exists (
				select 1 from MentorshipRequestMessage m
				where m.request = r and m.author <> r.mentor
				and m.createdAt > :since and m.createdAt <= :until
				and (r.mentorReadAt is null or m.createdAt > r.mentorReadAt)
				and (r.mentorMailedAt is null or m.createdAt > r.mentorMailedAt))
			""")
	int claimUnreadMessageMail(
			@Param("id") UUID id,
			@Param("since") Instant since,
			@Param("until") Instant until,
			@Param("at") Instant at);

	/**
	 * Open conversations where the mentor wrote in (since, until] and the requester neither read nor was mailed.
	 */
	@Query("""
			select r.id from MentorshipRequest r
			where (r.status in :statuses or r.acceptedAt is not null) and exists (
				select 1 from MentorshipRequestMessage m
				where m.request = r and m.author = r.mentor
				and m.createdAt > :since and m.createdAt <= :until
				and (r.menteeReadAt is null or m.createdAt > r.menteeReadAt)
				and (r.menteeMailedAt is null or m.createdAt > r.menteeMailedAt))
			""")
	List<UUID> findIdsWithMessagesUnreadByMentee(
			@Param("statuses") Collection<MentorshipRequestStatus> statuses,
			@Param("since") Instant since,
			@Param("until") Instant until);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update MentorshipRequest r set r.menteeMailedAt = :at
			where r.id = :id and exists (
				select 1 from MentorshipRequestMessage m
				where m.request = r and m.author = r.mentor
				and m.createdAt > :since and m.createdAt <= :until
				and (r.menteeReadAt is null or m.createdAt > r.menteeReadAt)
				and (r.menteeMailedAt is null or m.createdAt > r.menteeMailedAt))
			""")
	int claimUnreadMenteeMessageMail(
			@Param("id") UUID id,
			@Param("since") Instant since,
			@Param("until") Instant until,
			@Param("at") Instant at);

	/**
	 * The requester was just mailed about the mentor's decision, so the question or proposed times saved with it are
	 * not mailed again as an unread message. Leaves the persistence context alone: the caller keeps using the request.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update MentorshipRequest r set r.menteeMailedAt = :at where r.id = :id")
	void markMenteeMailed(@Param("id") UUID id, @Param("at") Instant at);

	@Modifying(flushAutomatically = true)
	@Query("update MentorshipRequest r set r.mentorReadAt = :at where r.id = :id")
	void markReadByMentor(@Param("id") UUID id, @Param("at") Instant at);

	@Modifying(flushAutomatically = true)
	@Query("update MentorshipRequest r set r.menteeReadAt = :at where r.id = :id")
	void markReadByRequester(@Param("id") UUID id, @Param("at") Instant at);

	/** Unanswered requests sent in [oldest, latest], outside any program or in an active one, not reminded yet. */
	@Query("""
			select r from MentorshipRequest r left join r.program p
			where r.status = com.dps.teknokent.domain.MentorshipRequestStatus.PENDING
			and r.createdAt >= :oldest and r.createdAt <= :latest and r.answerRemindedAt is null
			and (p is null or p.status = com.dps.teknokent.domain.ProgramStatus.ACTIVE)
			order by r.createdAt
			""")
	List<MentorshipRequest> findUnansweredForMentors(@Param("oldest") Instant oldest, @Param("latest") Instant latest);

	@Query("""
			select r from MentorshipRequest r join r.program p
			where r.status = com.dps.teknokent.domain.MentorshipRequestStatus.PENDING
			and r.createdAt >= :oldest and r.createdAt <= :latest and r.coordinatorAlertedAt is null
			and p.status = com.dps.teknokent.domain.ProgramStatus.ACTIVE
			order by r.createdAt
			""")
	List<MentorshipRequest> findUnansweredForCoordinators(
			@Param("oldest") Instant oldest, @Param("latest") Instant latest);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update MentorshipRequest r set r.answerRemindedAt = :at
			where r.id in :ids and r.answerRemindedAt is null
			and r.status = com.dps.teknokent.domain.MentorshipRequestStatus.PENDING
			""")
	int claimAnswerReminder(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("""
			update MentorshipRequest r set r.coordinatorAlertedAt = :at
			where r.id in :ids and r.coordinatorAlertedAt is null
			and r.status = com.dps.teknokent.domain.MentorshipRequestStatus.PENDING
			""")
	int claimCoordinatorAlert(@Param("ids") Collection<UUID> ids, @Param("at") Instant at);

	Optional<MentorshipRequest> findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
			UUID mentorId,
			UUID organizationId,
			MentorshipRequestStatus status);

	Optional<MentorshipRequest> findFirstByMentorIdAndOrganizationIdAndRequesterIdAndStatusOrderByCreatedAtDesc(
			UUID mentorId,
			UUID organizationId,
			UUID requesterId,
			MentorshipRequestStatus status);

	boolean existsByMentorIdAndOrganizationId(UUID mentorId, UUID organizationId);

	boolean existsByMentorIdAndOrganizationIdAndStatusIn(
			UUID mentorId,
			UUID organizationId,
			Collection<MentorshipRequestStatus> statuses);

	List<MentorshipRequest> findByOrganizationIdInAndStatus(
			Collection<UUID> organizationIds,
			MentorshipRequestStatus status);

	List<MentorshipRequest> findByMentorIdInAndStatus(Collection<UUID> mentorIds, MentorshipRequestStatus status);

	@Query("""
			select distinct r.organization.id from MentorshipRequest r
			where r.mentor.id = :mentorId and r.status in :statuses
			""")
	List<UUID> findOrganizationIdsByMentorIdAndStatusIn(
			@Param("mentorId") UUID mentorId,
			@Param("statuses") Collection<MentorshipRequestStatus> statuses);
}
