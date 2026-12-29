package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;

public record MeetingResponse(
		UUID id,
		@Nullable UUID mentorshipRequestId,
		UUID organizationId,
		String organizationName,
		@Nullable UUID mentorId,
		@Nullable String mentorName,
		Instant scheduledAt,
		Integer durationMinutes,
		String agenda,
		String notes,
		String outcomes,
		String meetLink,
		MeetingStatus status,
		boolean transcribeRequested,
		Instant botDispatchedAt,
		Instant heldConfirmedAt,
		@Nullable Instant noShowAt,
		@Nullable Instant cancelledAt,
		@Nullable UUID cancelledById,
		@Nullable String cancelledByName,
		@Nullable MeetingCancelCategory cancelCategory,
		@Nullable String cancelNote,
		boolean cancelledLate,
		// A startup booked one of the mentor's open times outright, with this note; false and null otherwise.
		boolean instantBooking,
		@Nullable String bookingNote,
		// Asked for face to face: it gets no link.
		boolean inPerson) {

	/** The same meeting without who cancelled it and their note; the category and the late flag stay. */
	public MeetingResponse withoutCancelDetails() {
		return new MeetingResponse(id, mentorshipRequestId, organizationId, organizationName, mentorId, mentorName,
				scheduledAt, durationMinutes, agenda, notes, outcomes, meetLink, status, transcribeRequested,
				botDispatchedAt, heldConfirmedAt, noShowAt, cancelledAt, null, null, cancelCategory, null,
				cancelledLate, instantBooking, bookingNote, inPerson);
	}

	public static MeetingResponse fromEntity(Meeting meeting) {
		return new MeetingResponse(
				meeting.getId(),
				meeting.getMentorshipRequest() == null ? null : meeting.getMentorshipRequest().getId(),
				meeting.getOrganization().getId(), Organization.visibleName(meeting.getOrganization()),
				meeting.getMentor() == null ? null : meeting.getMentor().getId(),
				meeting.getMentor() == null ? null : meeting.getMentor().getFullName(),
				meeting.getScheduledAt(), meeting.getDurationMinutes(), meeting.getAgenda(), meeting.getNotes(),
				meeting.getOutcomes(), meeting.getMeetLink(), meeting.getStatus(),
				meeting.isTranscribeRequested(), meeting.getBotDispatchedAt(), meeting.getHeldConfirmedAt(),
				meeting.getNoShowAt(), meeting.getCancelledAt(),
				meeting.getCancelledBy() == null ? null : meeting.getCancelledBy().getId(),
				meeting.getCancelledBy() == null ? null : meeting.getCancelledBy().getFullName(),
				meeting.getCancelCategory(), meeting.getCancelNote(), meeting.isCancelledLate(),
				meeting.isInstantBooking(), meeting.getBookingNote(), meeting.isInPerson());
	}
}
