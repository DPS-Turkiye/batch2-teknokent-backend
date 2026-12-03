package com.dps.teknokent.dto.requests;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A mentor's session before it is sent. */
public record PreviewMeetingRequest(
		@NotNull Instant scheduledAt,
		@NotNull @Min(1) @Max(CreateMeetingBatchRequest.MAX_MINUTES) Integer durationMinutes,
		@NotEmpty @Size(max = CreateMeetingBatchRequest.MAX_TEAMS) List<@NotNull @Valid MeetingRecipient> recipients) {
}
