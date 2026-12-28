package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Post-meeting ratings of a program's teams, as numbers only. The averages, {@code ratedMeetingCount} and
 * {@code feedbackCount} are the mentees' forms on held meetings. {@code mentorFeedbackCount} is the mentors' forms on
 * the same meetings, so both counts together are the rows of the feedback list. {@code unconfirmedFeedbackCount} is
 * either side's forms on past meetings nobody confirmed; they count nowhere until the meeting is confirmed.
 * {@code unconfirmedMeetingCount} is those meetings, and {@code noShowMeetingCount} the ones the team missed: with
 * {@code heldMeetingCount} they are every meeting that was due.
 * {@code questionAverages} follows the order of the questions the client asks; {@code distribution} counts the
 * answers given 1 to 5. Averages are null until a mentee has rated a meeting.
 */
public record ProgramMeetingRatingsResponse(
		UUID programId,
		int heldMeetingCount,
		int unconfirmedMeetingCount,
		int noShowMeetingCount,
		int ratedMeetingCount,
		int feedbackCount,
		int mentorFeedbackCount,
		int unconfirmedFeedbackCount,
		@Nullable Double average,
		List<Double> questionAverages,
		List<Integer> distribution) {
}
