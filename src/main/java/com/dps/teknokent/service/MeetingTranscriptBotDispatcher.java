package com.dps.teknokent.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MeetingTranscriptBotDispatcher {

	private final MeetingRepository meetingRepository;
	private final AssistantService assistantService;
	private final RecordingConsentService consentService;
	/** Rooms already logged as waiting for the busy bot account, so a wait is logged once, not every tick. */
	private final Set<String> waitingRooms = ConcurrentHashMap.newKeySet();

	// No transaction around the Vexa calls: each is a network round trip that must not hold a pool connection.
	public int dispatchDueMeetings(Instant now) {
		Instant from = now.minus(TranscriptBotConstants.DISPATCH_LOOKBACK_HOURS, ChronoUnit.HOURS);
		Instant until = now.plus(TranscriptBotConstants.DISPATCH_LOOKAHEAD_MINUTES, ChronoUnit.MINUTES);
		List<Meeting> due = meetingRepository
				.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
						MeetingStatus.SCHEDULED, from, until);

		Map<String, List<Meeting>> byLink = new LinkedHashMap<>();
		for (Meeting meeting : due) {
			String link = meeting.getMeetLink();
			if (link == null || link.isBlank()) {
				continue;
			}
			Integer durationMinutes = meeting.getDurationMinutes();
			int duration = durationMinutes == null
					? TranscriptBotConstants.DEFAULT_DURATION_MINUTES
					: durationMinutes;
			Instant endsAt = meeting.getScheduledAt().plus(duration, ChronoUnit.MINUTES);
			if (now.isAfter(endsAt) || MeetingRooms.isInAnotherTeamsRoom(meeting, meetingRepository)
					|| consentService.lacksConsent(meeting.getId()) || isRoomBlocked(link, now)) {
				continue;
			}
			byLink.computeIfAbsent(link.trim(), ignored -> new ArrayList<>()).add(meeting);
		}

		// A room that is no longer due (cancelled, or its slot ended while it waited) is logged afresh if it comes
		// back.
		waitingRooms.retainAll(byLink.keySet());
		int sent = 0;
		Instant dispatchedAt = now;
		for (Map.Entry<String, List<Meeting>> entry : byLink.entrySet()) {
			List<UUID> ids = entry.getValue().stream().map(Meeting::getId).toList();
			try {
				assistantService.addBot(new AddBotRequest(entry.getKey()));
			} catch (HttpClientErrorException.Conflict refused) {
				onConflict(entry.getKey(), ids, now);
				continue;
			} catch (RuntimeException error) {
				log.warn("Transcript bot could not join {}: {}", entry.getKey(), error.getMessage());
				if (isUnrecoverableJoinFailure(error)) {
					meetingRepository.markEndedAtProvider(ids, dispatchedAt);
				}
				continue;
			}
			waitingRooms.remove(entry.getKey());
			if (meetingRepository.markBotDispatched(ids, dispatchedAt) == 0) {
				// Every meeting in the room was cancelled while the bot was on its way; nothing else would call it
				// back.
				leave(entry.getKey());
				continue;
			}
			sent++;
		}
		return sent;
	}

	/** An earlier meeting still on in the same room, whose people did not agree, keeps this one's bot out. */
	private boolean isRoomBlocked(String link, Instant now) {
		return MeetingUrlParser.tryParse(link)
				.filter(room -> !consentService.blockedMeetings(room.nativeMeetingId(), now).isEmpty())
				.isPresent();
	}

	/**
	 * Vexa answers 409 both when this room already has a bot (a previous send that outran the read timeout) and when
	 * the signed-in bot account is busy in another room. Only the first is a dispatch; the second is retried next tick.
	 * A booked recording outranks a bot elsewhere unless that bot is itself recording another booked meeting now (Arya,
	 * 9 Dec), so such a bot is called back to free the account.
	 */
	private void onConflict(String link, List<UUID> ids, Instant now) {
		Optional<MeetingUrlParser.Parsed> room = MeetingUrlParser.tryParse(link);
		if (room.isEmpty()) {
			log.warn("Vexa refused a bot for a link the app cannot read; trying again next tick");
			return;
		}
		String nativeMeetingId = room.get().nativeMeetingId();
		Optional<Set<String>> running;
		try {
			running = assistantService.runningBotKeys();
		} catch (RuntimeException error) {
			log.warn("Vexa refused the bot for {} and its running bots are unknown; trying again next tick: {}",
					nativeMeetingId, error.getMessage());
			return;
		}
		if (running.isEmpty()) {
			log.warn("Vexa refused the bot for {} and its running bots are unknown; trying again next tick",
					nativeMeetingId);
			return;
		}
		String key = AssistantService.botKey(room.get().platform(), nativeMeetingId);
		if (running.get().contains(key)) {
			// Recorded so the watchdog tracks that bot instead of this dispatcher re-sending every tick.
			waitingRooms.remove(link);
			meetingRepository.markBotDispatched(ids, now);
			return;
		}
		if (waitingRooms.add(link)) {
			log.warn("The recording bot is busy in another room; {} waits for it and is tried again every tick",
					nativeMeetingId);
		}
		for (String other : running.get()) {
			freeForBookedRecording(other, now);
		}
	}

	private void freeForBookedRecording(String botKey, Instant now) {
		int split = botKey.indexOf(':');
		if (split <= 0 || split == botKey.length() - 1) {
			return;
		}
		String platform = botKey.substring(0, split);
		String nativeMeetingId = botKey.substring(split + 1);
		if (recordsBookedMeetingNow(nativeMeetingId, now)) {
			return;
		}
		try {
			assistantService.stopBot(platform, nativeMeetingId);
			log.warn("Called back the bot in {} so a booked recording can start", nativeMeetingId);
		} catch (RuntimeException error) {
			log.warn("Could not call back the bot in {}: {}", nativeMeetingId, error.getMessage());
		}
	}

	/** A meeting in that room with recording on, whose bot was sent and whose slot is on now. */
	private boolean recordsBookedMeetingNow(String nativeMeetingId, Instant now) {
		return meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, nativeMeetingId)
				.stream()
				.filter(meeting -> nativeMeetingId.equalsIgnoreCase(MeetingRooms.nativeMeetingId(meeting)))
				.anyMatch(meeting -> meeting.isTranscribeRequested()
						&& meeting.getBotDispatchedAt() != null
						&& MeetingRooms.withinBotWindow(meeting, now));
	}

	private void leave(String link) {
		MeetingUrlParser.tryParse(link).ifPresent(parsed -> {
			try {
				assistantService.stopBot(parsed.platform(), parsed.nativeMeetingId());
			} catch (RuntimeException error) {
				log.warn("Could not call back the bot of a cancelled meeting: {}", error.getMessage());
			}
		});
	}

	static boolean isUnrecoverableJoinFailure(Throwable error) {
		String text = error.getMessage() == null ? "" : error.getMessage().toLowerCase(Locale.ROOT);
		return text.contains("ended")
				|| text.contains("finished")
				|| text.contains("no longer")
				|| text.contains("destroyed");
	}
}
