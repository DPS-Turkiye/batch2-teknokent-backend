package com.dps.teknokent.dto.requests;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.dps.teknokent.domain.MeetingStatus;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A mentor's session with one or more teams, sent at once. Other mentors of a program get a copy only when the mentor
 * names them in {@code copyToMentorIds}.
 */
public record CreateMeetingBatchRequest(
		@NotNull Instant scheduledAt,
		@NotNull @Min(1) @Max(MAX_MINUTES) Integer durationMinutes,
		@Size(max = 10000) String agenda,
		@Size(max = 2048) String meetLink,
		Boolean transcribeRequested,
		List<@Size(max = 500) String> requestedDocuments,
		@NotEmpty @Size(max = MAX_TEAMS) List<@NotNull @Valid MeetingRecipient> recipients,
		@Size(max = MAX_TEAMS) Set<@NotNull UUID> copyToMentorIds) {

	public static final int MAX_MINUTES = 24 * 60;
	public static final int MAX_TEAMS = 200;

	/** The meeting with one of the teams, as a single create would send it. */
	public CreateMeetingRequest forRecipient(UUID mentorId, MeetingRecipient recipient) {
		return new CreateMeetingRequest(recipient.organizationId(), mentorId, scheduledAt, durationMinutes, agenda,
				null, null, meetLink, MeetingStatus.SCHEDULED, transcribeRequested, requestedDocuments,
				recipient.programId(), recipient.mentorshipRequestId());
	}
}
