package com.dps.teknokent.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.entity.ActionItem;

public interface ActionItemRepository extends JpaRepository<ActionItem, UUID> {

	@EntityGraph(attributePaths = { "createdBy", "gradedBy" })
	List<ActionItem> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

	List<ActionItem> findByMentorshipRequestIdInAndMentorshipRequestOrganizationIdOrderByCreatedAtDesc(
			Collection<UUID> mentorshipRequestIds, UUID organizationId);

	List<ActionItem> findByMentorshipRequestIdInAndMentorshipRequestMentorIdOrderByCreatedAtDesc(
			Collection<UUID> mentorshipRequestIds, UUID mentorId);

	Optional<ActionItem> findByIdAndOrganizationId(UUID id, UUID organizationId);

	boolean existsBySubmissionDocumentId(UUID submissionDocumentId);

	List<ActionItem> findByOrganizationIdAndOwnerIdAndStatusIn(
			UUID organizationId, UUID ownerId, Collection<ActionItemStatus> statuses);

	List<ActionItem> findByOrganizationIdInAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
			Collection<UUID> organizationIds, Instant from, Instant until);

	List<ActionItem> findByOrganizationIdAndStatusIn(UUID organizationId, Collection<ActionItemStatus> statuses);

	List<ActionItem> findByStatusInAndDeadlineRemindedAtIsNullAndDueDateBetween(
			Collection<ActionItemStatus> statuses, LocalDate from, LocalDate until);

	long countByOrganizationIdAndStatusNotInAndDueDateBefore(
			UUID organizationId, Collection<ActionItemStatus> statuses, LocalDate threshold);

	List<ActionItem> findByOrganizationIdInAndStatusNotInAndDueDateBefore(
			Collection<UUID> organizationIds,
			Collection<ActionItemStatus> statuses,
			LocalDate threshold);

	/**
	 * The tasks that are neither Ödevler nor cancelled, of these teams or set on a request, or a meeting on a request,
	 * made in these programs: a team that left a program is no longer among its teams, but its requests still name it.
	 */
	@Query("select item from ActionItem item"
			+ " left join fetch item.mentorshipRequest request"
			+ " left join fetch item.meeting meeting"
			+ " left join fetch meeting.mentorshipRequest meetingRequest"
			+ " where item.processAssignment = false"
			+ " and item.status <> com.dps.teknokent.domain.ActionItemStatus.CANCELLED"
			+ " and (item.organization.id in :organizationIds or request.program.id in :programIds"
			+ " or meetingRequest.program.id in :programIds)")
	List<ActionItem> findTasksOfTeamsOrPrograms(
			@Param("organizationIds") Collection<UUID> organizationIds,
			@Param("programIds") Collection<UUID> programIds);

	List<ActionItem> findByOrganizationIdInAndStatusNotInAndDueDateBetween(
			Collection<UUID> organizationIds,
			Collection<ActionItemStatus> statuses,
			LocalDate from,
			LocalDate to);

	@EntityGraph(attributePaths = { "organization", "owner", "gradedBy" })
	List<ActionItem> findByProgramAssignmentIdIn(Collection<UUID> programAssignmentIds);

	/** One team's copy of a program Ödev; the unique key allows at most one. */
	Optional<ActionItem> findByProgramAssignmentIdAndOrganizationId(UUID programAssignmentId, UUID organizationId);

	/** The program Ödevler the team already holds a copy of. */
	@Query("select item.programAssignment.id from ActionItem item"
			+ " where item.organization.id = :organizationId and item.programAssignment is not null")
	List<UUID> findProgramAssignmentIdsOfOrganization(@Param("organizationId") UUID organizationId);
}
