package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.dto.provider.ProviderBotDetails;
import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.dto.responses.TranscriptResponse;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class MeetingTranscriptBotWatchdog {

	/** Longer than any slot: a cancel comes before the start, and the bot stays at most for the slot. */
	private static final Duration RECALL_WINDOW = Duration.ofHours(4);
	/**
	 * The provider stamps a bot a moment before the send returns and the meeting is marked, so this much earlier
	 * counts.
	 */
	private static final Duration SEND_CLOCK_SKEW = Duration.ofMinutes(2);
	/**
	 * How a bot leaves a room nobody has spoken in yet: alone too long, nobody came, or it never got in. Being
	 * removed or refused by someone in the call is left alone, so the bot does not knock again.
	 */
	private static final Set<String> EARLY_EXITS = Set.of("left_alone", "startup_alone", "join_failure");

	private final MeetingRepository meetingRepository;
	private final MeetingService meetingService;
	private final AssistantService assistantService;
	private final MeetingRecordingFinisher finisher;
	private final RecordingConsentService consentService;
	private final ConcurrentHashMap<String, Instant> emptySince = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, Boolean> sawHumans = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, Integer> resends = new ConcurrentHashMap<>();

	public MeetingTranscriptBotWatchdog(MeetingRepository meetingRepository, MeetingService meetingService,
			AssistantService assistantService, MeetingRecordingFinisher finisher,
			RecordingConsentService consentService) {
		this.meetingRepository = meetingRepository;
		this.meetingService = meetingService;
		this.assistantService = assistantService;
		this.finisher = finisher;
		this.consentService = consentService;
	}

	public int closeFinishedMeetings(Instant now) {
		List<Meeting> live = meetingRepository
				.findByTranscribeRequestedTrueAndBotDispatchedAtIsNotNullAndStatus(MeetingStatus.SCHEDULED);
		forgetRoomsNoLongerLive(live);
		Map<String, Candidate> candidates = candidatesByNativeId(live, now);
		if (candidates.isEmpty()) {
			return 0;
		}

		Optional<Set<String>> running = runningBotKeys();
		if (running.isEmpty()) {
			return 0;
		}

		int closed = 0;
		for (Candidate candidate : candidates.values()) {
			// One meeting that cannot be closed must not keep the rest of this tick's meetings open.
			try {
				switch (verdict(candidate, running.get(), now)) {
				case CLOSE -> closed += closeAsStopped(candidate);
				case SEND_AGAIN -> sendAgain(candidate, now);
				case NEVER_ARRIVED -> sendFresh(candidate, now);
				case KEEP -> {
				}
				}
			} catch (RuntimeException error) {
				log.warn("Could not close meeting {} or send its bot again", candidate.nativeMeetingId, error);
			}
		}
		return closed;
	}

	private enum Verdict {
		KEEP, CLOSE, SEND_AGAIN, NEVER_ARRIVED
	}

	/**
	 * Calls back the bot of a meeting cancelled after its bot was sent (bots join a few minutes early), while that
	 * meeting's slot lasts. A room is left alone while any meeting there that is not cancelled could be running,
	 * whatever its status, since the bot is the same one. Every tick asks again while the bot is there, so a
	 * provider error is retried rather than leaving a bot in a room nobody comes to.
	 */
	public int recallCancelledBots(Instant now) {
		Map<String, String> platformByRoom = new LinkedHashMap<>();
		for (Meeting meeting : meetingRepository.findByStatusAndBotDispatchedAtIsNotNullAndCancelledAtAfter(
				MeetingStatus.CANCELLED, now.minus(RECALL_WINDOW))) {
			if (!MeetingRooms.withinBotWindow(meeting, now)) {
				continue;
			}
			MeetingUrlParser.tryParse(meeting.getMeetLink())
					.filter(parsed -> !roomInUse(parsed.nativeMeetingId(), now))
					.ifPresent(parsed -> platformByRoom.putIfAbsent(parsed.nativeMeetingId(), parsed.platform()));
		}
		if (platformByRoom.isEmpty()) {
			return 0;
		}
		Optional<Set<String>> running = runningBotKeys();
		if (running.isEmpty()) {
			return 0;
		}
		int recalled = 0;
		for (Map.Entry<String, String> room : platformByRoom.entrySet()) {
			if (!running.get().contains(AssistantService.botKey(room.getValue(), room.getKey()))) {
				continue;
			}
			try {
				assistantService.stopBot(room.getValue(), room.getKey());
				recalled++;
				log.info("Called back the bot of cancelled meeting room {}", room.getKey());
			} catch (RuntimeException error) {
				log.warn("Could not call back the bot of cancelled meeting room {}; trying again next tick: {}",
						room.getKey(), error.getMessage());
			}
		}
		return recalled;
	}

	private boolean roomInUse(String nativeMeetingId, Instant now) {
		return meetingRepository.findByMeetLinkContainingIgnoreCase(nativeMeetingId).stream()
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED)
				.filter(meeting -> MeetingUrlParser.tryParse(meeting.getMeetLink())
						.map(parsed -> parsed.nativeMeetingId().equals(nativeMeetingId))
						.orElse(false))
				.anyMatch(meeting -> MeetingRooms.withinBotWindow(meeting, now));
	}

	private Verdict verdict(Candidate candidate, Set<String> running, Instant now) {
		String key = AssistantService.botKey(candidate.platform, candidate.nativeMeetingId);
		boolean botStillThere = running.contains(key);
		if (!botStillThere) {
			if (leftBeforeAnyoneSpoke(candidate, key, now)) {
				// Who the old bot saw says nothing about the room the new one finds.
				emptySince.remove(key);
				sawHumans.remove(key);
				return Verdict.SEND_AGAIN;
			}
			forget(key);
			return noBotSince(candidate) ? Verdict.NEVER_ARRIVED : Verdict.CLOSE;
		}

		ProviderBotDetails details = botDetails(candidate);
		if (ProviderMeetingPresence.looksFinished(details == null ? null : details.status())) {
			forget(key);
			return Verdict.CLOSE;
		}

		int humans = ProviderMeetingPresence.humanCount(details);
		if (humans > 0) {
			sawHumans.put(key, Boolean.TRUE);
			emptySince.remove(key);
		} else if (humans == 0 && sawHumans.containsKey(key)) {
			Instant firstEmpty = emptySince.putIfAbsent(key, now);
			Instant emptyFrom = firstEmpty == null ? now : firstEmpty;
			if (!now.isBefore(emptyFrom.plus(TranscriptBotConstants.EMPTY_ROOM))) {
				forget(key);
				return Verdict.CLOSE;
			}
		}

		if (candidate.slotEndsAt != null && now.isAfter(
				candidate.slotEndsAt.plus(TranscriptBotConstants.SLOT_GRACE_MINUTES, ChronoUnit.MINUTES))) {
			forget(key);
			return Verdict.CLOSE;
		}
		return Verdict.KEEP;
	}

	/**
	 * A bot that left on its own while the slot still runs and before anyone was heard is not a finished meeting:
	 * people come late, and closing it then loses the whole transcript. Anything unclear (the provider cannot say
	 * why it left, or what it heard) closes as before.
	 */
	private boolean leftBeforeAnyoneSpoke(Candidate candidate, String key, Instant now) {
		if (candidate.slotEndsAt == null || !now.isBefore(candidate.slotEndsAt
				.minus(TranscriptBotConstants.RESEND_MIN_SLOT_LEFT_MINUTES, ChronoUnit.MINUTES))) {
			return false;
		}
		if (resends.getOrDefault(key, 0) >= TranscriptBotConstants.MAX_BOT_RESENDS) {
			return false;
		}
		try {
			String reason = assistantService.latestCompletionReason(candidate.platform, candidate.nativeMeetingId);
			if (reason == null || !EARLY_EXITS.contains(reason.trim().toLowerCase(Locale.ROOT))) {
				return false;
			}
			TranscriptResponse heard = assistantService.getTranscript(candidate.platform, candidate.nativeMeetingId);
			return heard.segments().stream().allMatch(segment -> segment.text().isBlank());
		} catch (RuntimeException error) {
			log.debug("Could not tell why the bot left {}: {}", candidate.nativeMeetingId, error.getMessage());
			return false;
		}
	}

	/** Every attempt counts, sent or not, so a room the provider keeps refusing is closed after a few ticks. */
	private void sendAgain(Candidate candidate, Instant now) {
		if (!consentService.blockedMeetings(candidate.nativeMeetingId, now).isEmpty()) {
			// The dispatcher sends it once everyone agrees; until then there is no bot to watch.
			meetingRepository.clearBotDispatched(candidate.meetingIds, now);
			return;
		}
		String key = AssistantService.botKey(candidate.platform, candidate.nativeMeetingId);
		int attempt = resends.merge(key, 1, Integer::sum);
		log.info("The bot left {} before anyone spoke; sending it again ({}/{})", candidate.nativeMeetingId, attempt,
				TranscriptBotConstants.MAX_BOT_RESENDS);
		try {
			assistantService.addBot(new AddBotRequest(candidate.meetingUrl));
		} catch (HttpClientErrorException.Conflict alreadyThere) {
			log.debug("A bot is already in {}", candidate.nativeMeetingId);
		}
		// The join grace starts again, so the new bot gets its minutes to come in before it is judged.
		meetingRepository.markBotResent(candidate.meetingIds, now);
	}

	/**
	 * The provider holds no bot for this room since the meeting's bot was marked sent: the send never took (on 9 Dec a
	 * 409 from the busy bot account was taken for "already there"). Closing it would call a meeting nobody recorded
	 * completed and look for a transcript that does not exist. Anything unclear closes as before.
	 */
	private boolean noBotSince(Candidate candidate) {
		try {
			return !assistantService.hadBotSince(candidate.platform, candidate.nativeMeetingId,
					candidate.sentAt.minus(SEND_CLOCK_SKEW));
		} catch (RuntimeException error) {
			log.debug("Could not tell whether a bot ever reached {}: {}", candidate.nativeMeetingId,
					error.getMessage());
			return false;
		}
	}

	/** Back to the dispatcher, which sends it again while the slot lasts; after that the meeting stays as it was. */
	private void sendFresh(Candidate candidate, Instant now) {
		int reopened = meetingRepository.clearBotDispatched(candidate.meetingIds, now);
		log.warn("No bot ever reached {}; {} meeting(s) go back to the dispatcher instead of closing",
				candidate.nativeMeetingId, reopened);
	}

	private int closeAsStopped(Candidate candidate) {
		try {
			assistantService.stopBot(candidate.platform, candidate.nativeMeetingId);
		} catch (RuntimeException error) {
			log.warn("Could not stop leftover bot {}: {}", candidate.nativeMeetingId, error.getMessage());
		}
		List<UUID> stopped = meetingService.markBotStopped(candidate.nativeMeetingId);
		if (stopped.isEmpty()) {
			return 0;
		}
		log.info("Meeting {} ended without a stop request; closing {} row(s)",
				candidate.nativeMeetingId, stopped.size());
		// The bot is already gone, so its transcript is complete. The meeting is closed, so this runs only once.
		finisher.finishLater(stopped, candidate.platform, candidate.nativeMeetingId, Duration.ZERO);
		return stopped.size();
	}

	private @Nullable ProviderBotDetails botDetails(Candidate candidate) {
		try {
			return assistantService.botDetails(candidate.platform, candidate.nativeMeetingId);
		} catch (RuntimeException error) {
			log.debug("Could not read bot details for {}: {}", candidate.nativeMeetingId, error.getMessage());
			return null;
		}
	}

	private record Candidate(String nativeMeetingId, String platform, String meetingUrl, @Nullable Instant slotEndsAt,
			Instant sentAt, List<UUID> meetingIds) {

		Candidate with(Candidate other) {
			List<UUID> ids = new ArrayList<>(meetingIds);
			ids.addAll(other.meetingIds);
			boolean otherEndsLater = slotEndsAt == null
					|| (other.slotEndsAt != null && other.slotEndsAt.isAfter(slotEndsAt));
			Candidate longer = otherEndsLater && other.slotEndsAt != null ? other : this;
			Instant firstSent = other.sentAt.isBefore(sentAt) ? other.sentAt : sentAt;
			return new Candidate(nativeMeetingId, platform, longer.meetingUrl, longer.slotEndsAt, firstSent, ids);
		}
	}

	private Map<String, Candidate> candidatesByNativeId(List<Meeting> live, Instant now) {
		Map<String, Candidate> candidates = new LinkedHashMap<>();
		Instant joinGraceCutoff = now.minus(
				TranscriptBotConstants.JOIN_GRACE_MINUTES, ChronoUnit.MINUTES);
		for (Meeting meeting : live) {
			Instant dispatchedAt = meeting.getBotDispatchedAt();
			if (dispatchedAt == null || dispatchedAt.isAfter(joinGraceCutoff)) {
				continue;
			}
			String meetLink = meeting.getMeetLink();
			if (meetLink == null || meetLink.isBlank()) {
				continue;
			}
			// Never closed for its bot, so it would go on ending later bots in its room; the consent step recalls its
			// own.
			if (consentService.isHidden(meeting)) {
				continue;
			}
			try {
				MeetingUrlParser.Parsed parsed = MeetingUrlParser.parse(meetLink);
				Integer durationMinutes = meeting.getDurationMinutes();
				int duration = durationMinutes == null
						? TranscriptBotConstants.DEFAULT_DURATION_MINUTES
						: durationMinutes;
				Instant scheduledAt = meeting.getScheduledAt();
				Instant endsAt = scheduledAt == null
						? null
						: scheduledAt.plus(duration, ChronoUnit.MINUTES);
				Candidate next = new Candidate(parsed.nativeMeetingId(), parsed.platform(), meetLink.trim(), endsAt,
						dispatchedAt, List.of(meeting.getId()));
				candidates.merge(parsed.nativeMeetingId(), next, Candidate::with);
			} catch (RuntimeException unsupportedLink) {
				log.debug("Skipping unsupported meeting link {}", meetLink);
			}
		}
		return candidates;
	}

	private Optional<Set<String>> runningBotKeys() {
		try {
			return assistantService.runningBotKeys();
		} catch (RuntimeException error) {
			log.warn("Could not read running bots from the provider: {}", error.getMessage());
			return Optional.empty();
		}
	}

	/**
	 * A meeting closed elsewhere (stopped by hand, cancelled, marked held) never reaches {@link #forget}; without
	 * this its room would keep its count into next week's meeting there.
	 */
	private void forgetRoomsNoLongerLive(List<Meeting> live) {
		Set<String> liveRooms = new HashSet<>();
		for (Meeting meeting : live) {
			MeetingUrlParser.tryParse(meeting.getMeetLink()).ifPresent(
					parsed -> liveRooms.add(AssistantService.botKey(parsed.platform(), parsed.nativeMeetingId())));
		}
		emptySince.keySet().retainAll(liveRooms);
		sawHumans.keySet().retainAll(liveRooms);
		resends.keySet().retainAll(liveRooms);
	}

	private void forget(String key) {
		emptySince.remove(key);
		sawHumans.remove(key);
		resends.remove(key);
	}
}
