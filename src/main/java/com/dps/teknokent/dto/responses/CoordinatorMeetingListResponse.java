package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingCadence;
import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;

/**
 * One page of the meetings in the caller's programs between {@code from} and {@code to} (inclusive days in the app's
 * time zone), newest first. {@code programs} are every program the caller may filter by; {@code mentors} and
 * {@code statusCounts} cover the range and program before the mentor and status filters, so the filters can offer
 * them. Names only, no e-mails.
 */
public record CoordinatorMeetingListResponse(
		LocalDate from,
		LocalDate to,
		PageResponse<Row> meetings,
		List<Option> programs,
		List<Option> mentors,
		List<StatusCount> statusCounts) {

	/**
	 * {@code mode} is what the team asked for in its request, and {@code cadence} comes from the request's format or
	 * an ongoing mentorship; both are null when the meeting says neither, rather than guessed. A cancelled meeting
	 * carries its category, who cancelled it and whether it was a late cancel (under 24 hours before the start), but
	 * never the cancel note; the rest have none.
	 */
	public record Row(
			UUID id,
			Instant scheduledAt,
			int durationMinutes,
			UUID programId,
			String programName,
			@Nullable UUID mentorId,
			@Nullable String mentorName,
			UUID organizationId,
			String organizationName,
			@Nullable String topic,
			@Nullable MeetingMode mode,
			@Nullable MeetingCadence cadence,
			MeetingListStatus status,
			@Nullable MeetingCancelCategory cancelCategory,
			@Nullable String cancelledByName,
			boolean cancelledLate) {
	}

	public record Option(UUID id, String name) {
	}

	public record StatusCount(MeetingListStatus status, int count) {
	}
}
