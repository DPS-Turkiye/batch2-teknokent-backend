package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

final class MeetingRooms {

	/** Kept in step with {@code MEET_LINK_FALLBACK_LEAD_MS} in the web app. */
	private static final Duration LINK_FALLBACK_LEAD = Duration.ofMinutes(30);

	private MeetingRooms() {
	}

	/**
	 * The copies of one session: the meeting itself, every meeting its creator planned for the same start, and every
	 * meeting in the same room at that start, however its link is spelled. Mentors reuse one personal Meet room for
	 * every team, so the room alone never joins two
	 * meetings; without a start time a meeting is a room of its own.
	 */
	static List<Meeting> of(Meeting meeting, MeetingRepository meetingRepository) {
		Map<UUID, Meeting> room = new LinkedHashMap<>();
		room.put(meeting.getId(), meeting);
		String nativeId = nativeMeetingId(meeting);
		Instant scheduledAt = meeting.getScheduledAt();
		if (meeting.getCreatedBy() != null && scheduledAt != null) {
			for (Meeting mate : meetingRepository.findByCreatedByIdAndScheduledAt(
					meeting.getCreatedBy().getId(), scheduledAt)) {
				room.putIfAbsent(mate.getId(), mate);
			}
		}
		if (nativeId != null && scheduledAt != null) {
			for (Meeting mate : meetingRepository.findByMeetLinkContainingIgnoreCase(nativeId)) {
				if (nativeId.equalsIgnoreCase(nativeMeetingId(mate)) && scheduledAt.equals(mate.getScheduledAt())) {
					room.putIfAbsent(mate.getId(), mate);
				}
			}
		}
		String meetLink = meeting.getMeetLink();
		if (hasText(meetLink) && scheduledAt != null) {
			for (Meeting mate : meetingRepository.findByMeetLinkAndScheduledAt(meetLink, scheduledAt)) {
				room.putIfAbsent(mate.getId(), mate);
			}
		}
		if (nativeId == null && meeting.getMentor() != null && scheduledAt != null) {
			for (Meeting mate : meetingRepository.findByMentorIdAndScheduledAt(
					meeting.getMentor().getId(), scheduledAt)) {
				if (nativeMeetingId(mate) == null) {
					room.putIfAbsent(mate.getId(), mate);
				}
			}
		}
		// A team can start its own meeting in any room at any time, which makes it no copy of another team's.
		room.values().removeIf(mate -> !mate.getId().equals(meeting.getId()) && !sameTeam(meeting, mate)
				&& (meeting.getMentor() == null || mate.getMentor() == null));
		return List.copyOf(room.values());
	}

	static @Nullable String nativeMeetingId(@Nullable Meeting meeting) {
		if (meeting == null) {
			return null;
		}
		return MeetingUrlParser.tryParse(meeting.getMeetLink())
				.map(MeetingUrlParser.Parsed::nativeMeetingId)
				.orElse(null);
	}

	static boolean sameTeam(Meeting one, Meeting other) {
		return one.getOrganization() != null && other.getOrganization() != null
				&& one.getOrganization().getId().equals(other.getOrganization().getId());
	}

	/** A team's own meeting, without a mentor, in a room where a mentor meets another team: it gets nothing of it. */
	static boolean isInAnotherTeamsRoom(Meeting meeting, List<Meeting> room) {
		return meeting.getMentor() == null && room.stream()
				.anyMatch(other -> other.getMentor() != null && !sameTeam(meeting, other));
	}

	static boolean isInAnotherTeamsRoom(Meeting meeting, MeetingRepository meetingRepository) {
		String nativeId = nativeMeetingId(meeting);
		if (meeting.getMentor() != null || nativeId == null) {
			return false;
		}
		return isInAnotherTeamsRoom(meeting, meetingRepository.findByMeetLinkContainingIgnoreCase(nativeId).stream()
				.filter(other -> other.getStatus() != MeetingStatus.CANCELLED)
				.filter(other -> nativeId.equalsIgnoreCase(nativeMeetingId(other)))
				.toList());
	}

	/**
	 * When a meeting takes over its room. A team's own meeting set to start while a mentor meets another team there
	 * waits for the end of that meeting's slot; from then on that team may really be the one speaking.
	 */
	static Instant takesRoomAt(Meeting meeting, List<Meeting> room) {
		Instant start = meeting.getScheduledAt();
		if (meeting.getMentor() != null) {
			return start;
		}
		return room.stream()
				.filter(other -> other.getMentor() != null && !sameTeam(meeting, other))
				.filter(other -> !start.isBefore(other.getScheduledAt()))
				.map(other -> slotEnd(other, other.getScheduledAt()))
				.filter(start::isBefore)
				.max(Instant::compareTo)
				.orElse(start);
	}

	/** From when its bot may be sent until its slot, with the grace, is over. */
	static boolean withinBotWindow(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		if (start == null) {
			return false;
		}
		Instant opens = start.minus(TranscriptBotConstants.BOT_JOIN_LEAD_MINUTES, ChronoUnit.MINUTES);
		return !now.isBefore(opens) && !slotOver(meeting, now);
	}

	/** Its slot, with the grace, is over; a meeting without a start never is. */
	static boolean slotOver(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		if (start == null) {
			return false;
		}
		return !now
				.isBefore(slotEnd(meeting, start).plus(TranscriptBotConstants.SLOT_GRACE_MINUTES, ChronoUnit.MINUTES));
	}

	/** When its people may add a link themselves because Menton has made none: from shortly before it to its end. */
	static boolean mayAddLinkAt(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		return !now.isBefore(start.minus(LINK_FALLBACK_LEAD)) && now.isBefore(slotEnd(meeting, start));
	}

	private static Instant slotEnd(Meeting meeting, Instant start) {
		Integer minutes = meeting.getDurationMinutes();
		return start.plus(minutes == null ? TranscriptBotConstants.DEFAULT_DURATION_MINUTES : minutes,
				ChronoUnit.MINUTES);
	}

	private static boolean hasText(@Nullable String value) {
		return value != null && !value.isBlank();
	}
}
