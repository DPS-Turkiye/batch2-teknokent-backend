package com.dps.teknokent.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.domain.TeamChangeKind;
import com.dps.teknokent.domain.TeamChangeStatus;
import com.dps.teknokent.entity.TeamChangeRequest;

public interface TeamChangeRequestRepository extends JpaRepository<TeamChangeRequest, UUID> {

	List<TeamChangeRequest> findByProgramIdAndStatusOrderByCreatedAtAsc(UUID programId, TeamChangeStatus status);

	long countByProgramIdAndStatus(UUID programId, TeamChangeStatus status);

	List<TeamChangeRequest> findByOrganizationIdAndStatusOrderByCreatedAtAsc(
			UUID organizationId, TeamChangeStatus status);

	List<TeamChangeRequest> findByOrganizationIdAndKindAndStatus(
			UUID organizationId, TeamChangeKind kind, TeamChangeStatus status);

	boolean existsByMemberIdAndOrganizationIdAndStatus(UUID memberId, UUID organizationId, TeamChangeStatus status);

	boolean existsByMemberIdAndOrganizationIdAndStatusAndKindNot(
			UUID memberId, UUID organizationId, TeamChangeStatus status, TeamChangeKind kind);

	boolean existsByIdAndProgramId(UUID id, UUID programId);

	boolean existsByIdAndStatus(UUID id, TeamChangeStatus status);
}
