package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

/**
 * The part of a room's recording that belongs to one session. Mentors reuse one room, and a bot still there when the
 * next session starts records both, so each team is given only what was said between its own start and the next one.
 *
 * @param shared whether another session was in the room close enough for one bot to have heard both
 */
record RecordingPart(@Nullable Instant from, @Nullable Instant until, boolean shared) {

	static final RecordingPart WHOLE = new RecordingPart(null, null, false);
	/** No bot stays longer, so a session further back cannot be in the same recording. */
	private static final Duration ONE_BOT_AT_MOST = Duration.ofHours(12);
	/** Bots come minutes before the start; anything said earlier than this is an older recording in the room. */
	private static final Duration EARLIEST_BOT = Duration.ofHours(1);
	/** Vexa 0.12 sends each start as Unix seconds; older versions sent seconds since the meeting began. */
	static final double EPOCH_SECONDS_FLOOR = 1_000_000_000d;

	/** The part of the session that started at {@code startsAt}, among the room's meetings begun by {@code now}. */
	static RecordingPart of(Instant startsAt, String nativeMeetingId, MeetingRepository meetingRepository,
			Instant now) {
		List<Meeting> held = meetingRepository.findByMeetLinkContainingIgnoreCase(nativeMeetingId).stream()
				.filter(meeting -> nativeMeetingId.equalsIgnoreCase(MeetingRooms.nativeMeetingId(meeting)))
				.filter(meeting -> !meeting.didNotTakePlace())
				.toList();
		List<Instant> begun = held.stream()
				.filter(meeting -> !MeetingRooms.interruptsAnotherTeam(meeting, held))
				.map(Meeting::getScheduledAt)
				.filter(start -> !start.isAfter(now))
				.toList();
		boolean afterAnother = begun.stream().anyMatch(start -> start.isBefore(startsAt)
				&& start.isAfter(startsAt.minus(ONE_BOT_AT_MOST)));
		Instant next = begun.stream().filter(start -> start.isAfter(startsAt)).min(Instant::compareTo).orElse(null);
		return new RecordingPart(afterAnother ? startsAt : startsAt.minus(EARLIEST_BOT), next,
				afterAnother || next != null);
	}

	/** Words without a usable time cannot be told apart, so a shared recording leaves them out. */
	boolean covers(@Nullable Double startSeconds) {
		if (startSeconds == null || startSeconds < EPOCH_SECONDS_FLOOR) {
			return !shared;
		}
		Instant at = Instant.ofEpochMilli((long) (startSeconds * 1000));
		return (from == null || !at.isBefore(from)) && (until == null || at.isBefore(until));
	}
}
