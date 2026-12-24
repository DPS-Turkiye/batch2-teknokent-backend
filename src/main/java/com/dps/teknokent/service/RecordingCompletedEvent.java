package com.dps.teknokent.service;

import java.util.List;
import java.util.UUID;

/** People completed these meetings, the copies of one session, while the bot in their room was still recording. */
public record RecordingCompletedEvent(String platform, String nativeMeetingId, List<UUID> meetingIds) {
}
