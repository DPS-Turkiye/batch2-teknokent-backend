package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;

public record MentorshipRequestResponse(
		UUID id,
		UUID requesterId,
		String requesterName,
		UUID organizationId,
		String organizationName,
		UUID mentorId,
		String mentorName,
		String requestedForName,
		String supportArea,
		String summary,
		MentorshipRequestUrgency urgency,
		MentorshipRequestFormat mentorshipFormat,
		MeetingMode meetingMode,
		MentorshipRequestStatus status,
		String requesterMessage,
		@Nullable String mentorMessage,
		String rejectionReason,
		Instant createdAt,
		Instant updatedAt,
		List<MentorshipRequestMessageResponse> messages,
		@Nullable RecommendationSnapshotResponse recommendationSnapshot,
		Integer plannedSessionCount,
		Instant mentorReadAt,
		Instant menteeReadAt,
		String expectedOutcome,
		/* The mentee's program when they asked; null for a startup outside any program. */
		@Nullable UUID programId,
		@Nullable String programName,
		/* When it was first accepted; kept if the request is closed later. */
		@Nullable Instant acceptedAt,
		/* Whether its mentor and requester can still write to each other here. */
		boolean takesMessages,
		/* Whether the requester is still on this startup, so a meeting planned from the chat is with them. */
		boolean requesterOnTeam) {

	/** The request as its reader may see it: {@code mentorMessage} is null for who does not read the chat. */
	public static MentorshipRequestResponse fromEntity(
			MentorshipRequest request,
			@Nullable String mentorMessage,
			List<MentorshipRequestMessageResponse> messages,
			@Nullable RecommendationSnapshotResponse recommendationSnapshot) {
		return new MentorshipRequestResponse(
				request.getId(),
				request.getRequester().getId(),
				request.getRequester().getFullName(),
				request.getOrganization().getId(),
				Organization.visibleName(request.getOrganization()),
				request.getMentor().getId(),
				request.getMentor().getFullName(),
				request.getRequestedForName(),
				request.getSupportArea(),
				request.getSummary(),
				request.getUrgency(),
				request.getMentorshipFormat(),
				request.getMeetingMode(),
				request.getStatus(),
				request.getRequesterMessage(),
				mentorMessage,
				request.getRejectionReason(),
				request.getCreatedAt(),
				request.getUpdatedAt(),
				List.copyOf(messages),
				recommendationSnapshot,
				request.getPlannedSessionCount(),
				request.getMentorReadAt(),
				request.getMenteeReadAt(),
				request.getExpectedOutcome(),
				request.getProgram() == null ? null : request.getProgram().getId(),
				request.getProgram() == null ? null : request.getProgram().getName(),
				request.getAcceptedAt(),
				request.takesMessages(),
				request.isRequesterOnTeam());
	}
}
