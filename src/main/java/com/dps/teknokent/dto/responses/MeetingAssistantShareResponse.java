package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/** {@code consentMissing}: not everyone agrees to the recording, so its transcript and report stay hidden. */
public record MeetingAssistantShareResponse(
		UUID meetingId,
		@Nullable JsonNode transcript,
		@Nullable String transcriptUrl,
		@Nullable Instant transcriptPublishedAt,
		@Nullable JsonNode report,
		@Nullable String reportUrl,
		@Nullable Instant reportPublishedAt,
		boolean consentMissing) {

	public static MeetingAssistantShareResponse empty(UUID meetingId) {
		return new MeetingAssistantShareResponse(meetingId, null, null, null, null, null, null, false);
	}

	public static MeetingAssistantShareResponse withoutConsent(UUID meetingId) {
		return new MeetingAssistantShareResponse(meetingId, null, null, null, null, null, null, true);
	}
}
