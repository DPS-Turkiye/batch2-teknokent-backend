package com.dps.teknokent.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** People completed these meetings, the copies of one session, while the bot in their room was still recording. */
public record RecordingCompletedEvent(String platform, String nativeMeetingId, Instant startsAt, Instant botSentAt,
		List<UUID> meetingIds) {
}
