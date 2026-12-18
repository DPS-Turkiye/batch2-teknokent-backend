package com.dps.teknokent.dto.requests;

import com.dps.teknokent.domain.MeetingCapPeriod;
import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** At most {@code limit} meetings each {@code period}; both null for no cap. */
public record UpdateMentorMeetingCapRequest(
		@Min(1) @Max(UpdateMentorMeetingCapRequest.MAX_LIMIT) Integer limit,
		MeetingCapPeriod period) {

	/** The same bound as the database's check on {@code mentor_profile.meeting_cap}. */
	public static final int MAX_LIMIT = 50;

	@JsonIgnore
	@AssertTrue(message = "Send both limit and period, or neither.")
	public boolean isWholeCap() {
		return (limit == null) == (period == null);
	}
}
