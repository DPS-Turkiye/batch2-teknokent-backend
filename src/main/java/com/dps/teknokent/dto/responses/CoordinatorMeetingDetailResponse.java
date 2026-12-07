package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingFeedbackSide;

/**
 * What a coordinator or an admin may see of one meeting: its list row, the request's goal and who asked, when it was
 * confirmed held, marked a no-show or cancelled, and the feedback scores. Never notes, transcripts, AI summaries,
 * action items
 * or the free text of a feedback.
 */
public record CoordinatorMeetingDetailResponse(
		CoordinatorMeetingListResponse.Row meeting,
		@Nullable String goal,
		@Nullable String requesterName,
		@Nullable Instant heldConfirmedAt,
		@Nullable Instant noShowAt,
		@Nullable Instant cancelledAt,
		List<Rating> ratings) {

	/** {@code scores} follow the questions of the side's own form. */
	public record Rating(MeetingFeedbackSide side, List<Integer> scores, Instant submittedAt) {
	}
}
