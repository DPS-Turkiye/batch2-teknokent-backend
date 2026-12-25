package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.RecordingConsentKind;
import com.dps.teknokent.entity.Meeting;

/** A meeting in one of the caller's lists of recording consents, still open or given. */
public record RecordingConsentMeetingResponse(UUID meetingId, Instant startsAt, @Nullable String agenda,
		@Nullable String mentorName, String organizationName, RecordingConsentKind myAnswer) {

	public static RecordingConsentMeetingResponse of(Meeting meeting, RecordingConsentKind myAnswer) {
		return new RecordingConsentMeetingResponse(meeting.getId(), meeting.getScheduledAt(), meeting.getAgenda(),
				meeting.getMentor() == null ? null : meeting.getMentor().getFullName(),
				meeting.getOrganization().getName(), myAnswer);
	}
}
