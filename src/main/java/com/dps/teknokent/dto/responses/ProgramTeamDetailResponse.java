package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MentorshipRequestStatus;

/** The Takımlar drawer: the team lead, the code and joined members, and the team's mentorships in the program. */
public record ProgramTeamDetailResponse(
		UUID organizationId,
		String name,
		@Nullable String sector,
		@Nullable Person lead,
		String code,
		List<Person> members,
		List<CoordinatorMentorshipResponse> mentorships,
		List<ClosableRequest> closableRequests) {

	/** A request staff may close; {@code meetingAt} is its planned meeting, which closing it cancels. */
	public record ClosableRequest(UUID id, String mentorName, String topic, MentorshipRequestStatus status,
			Instant createdAt, @Nullable Instant meetingAt) {
	}

	public record Person(UUID id, String name, String jobTitle, String email, Instant joinedAt) {
	}
}
