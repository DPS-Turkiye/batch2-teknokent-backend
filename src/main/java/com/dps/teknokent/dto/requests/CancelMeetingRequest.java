package com.dps.teknokent.dto.requests;

import com.dps.teknokent.domain.MeetingCancelCategory;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CancelMeetingRequest(
		@NotNull MeetingCancelCategory category,
		@Size(max = 500) String note) {
}
