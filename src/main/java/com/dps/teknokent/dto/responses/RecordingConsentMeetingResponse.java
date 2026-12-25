package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.entity.Meeting;

/** A meeting in the caller's list of recording consents, waiting or given. */
public record RecordingConsentMeetingResponse(UUID meetingId, Instant startsAt, @Nullable String agenda,
		@Nullable String mentorName, String organizationName) {

	public static RecordingConsentMeetingResponse of(Meeting meeting) {
		return new RecordingConsentMeetingResponse(meeting.getId(), meeting.getScheduledAt(), meeting.getAgenda(),
				meeting.getMentor() == null ? null : meeting.getMentor().getFullName(),
				meeting.getOrganization().getName());
	}
}
