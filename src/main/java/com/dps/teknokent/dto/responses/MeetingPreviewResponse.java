package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.UUID;

/** Who a mentor's session would reach: its teams, and the other mentors of their programs it may be copied to. */
public record MeetingPreviewResponse(int teamCount, boolean callerBusy, List<Mentor> otherMentors) {

	/** Whether the mentor is booked then, never with whom. */
	public record Mentor(UUID id, String fullName, boolean busy) {
	}
}
