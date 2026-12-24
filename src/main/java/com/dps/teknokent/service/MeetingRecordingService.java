package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

/** Ends a meeting's recording when people say the meeting is over, rather than waiting for the room to fall silent. */
@Slf4j
@Service
public class MeetingRecordingService {

	private static final Duration JOIN_LEAD = Duration.ofMinutes(TranscriptBotConstants.BOT_JOIN_LEAD_MINUTES);
	/** After this long since the start the bot has left on its own, so a provider that still fails is let be. */
	private static final Duration RETRY_WINDOW = Duration.ofDays(1);

	private final DomainLookupService domainLookupService;
	private final AssistantService assistantService;
	private final MeetingService meetingService;
	private final MeetingRecordingFinisher finisher;
	private final MeetingRepository meetingRepository;
	private final Executor background;
	/**
	 * Completed recordings whose bot has not been stopped yet; an entry is taken out by whoever works on it.
	 * shortcut: in memory, so a restart while the provider is failing forgets them; keep them in the database if that
	 * loses a transcript.
	 */
	private final Set<RecordingCompletedEvent> waiting = ConcurrentHashMap.newKeySet();

	public MeetingRecordingService(DomainLookupService domainLookupService, AssistantService assistantService,
			MeetingService meetingService, MeetingRecordingFinisher finisher, MeetingRepository meetingRepository,
			@Qualifier("aiTaskExecutor") Executor background) {
		this.domainLookupService = domainLookupService;
		this.assistantService = assistantService;
		this.meetingService = meetingService;
		this.finisher = finisher;
		this.meetingRepository = meetingRepository;
		this.background = background;
	}

	/**
	 * The mentor ended the meeting or opened its evaluation: the bot leaves now and the notes follow. A meeting
	 * with no bot in it, or one not started yet, is left as it is, so the call is safe to repeat.
	 */
	public void finishByMentor(UUID meetingId, UUID mentorId) {
		Meeting meeting = domainLookupService.requireMeeting(meetingId);
		AppUser mentor = meeting.getMentor();
		if (mentor == null || !mentor.getId().equals(mentorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingMentorOnly"));
		}
		if (!meeting.isTranscribeRequested() || meeting.getStatus() != MeetingStatus.SCHEDULED
				|| meeting.getBotDispatchedAt() == null || meeting.getScheduledAt().isAfter(Instant.now())) {
			return;
		}
		MeetingUrlParser.tryParse(meeting.getMeetLink()).ifPresent(room -> {
			try {
				assistantService.stopBot(room.platform(), room.nativeMeetingId());
			} catch (RuntimeException error) {
				// Still recording: closing now would leave the bot in the room with nothing to collect it later.
				log.warn("Could not stop the bot of meeting {}; the watchdog closes it later: {}", meetingId,
						error.getMessage());
				return;
			}
			finish(meetingService.markBotStopped(room.nativeMeetingId()), room.platform(), room.nativeMeetingId());
		});
	}

	/** "Botu durdur" on the assistant page: the same notes as an ended meeting, for whoever may stop it. */
	public void stopByParticipant(UUID callerId, String platform, String nativeMeetingId) {
		AssistantService.StoppedRoom room = assistantService.stopBot(callerId, platform, nativeMeetingId);
		finish(room.closedMeetingIds(), room.platform(), room.nativeMeetingId());
	}

	/**
	 * After commit and on a background thread, so the provider is never called for a save that rolled back, and a slow
	 * or failing provider neither holds nor undoes one that did not.
	 */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	public void onCompleted(RecordingCompletedEvent completed) {
		waiting.add(completed);
		background.execute(() -> collect(completed));
	}

	/** Tries again the completed recordings whose bot could not be stopped; called every tick of the bot scheduler. */
	public void collectWaiting() {
		List.copyOf(waiting).forEach(this::collect);
	}

	private void collect(RecordingCompletedEvent completed) {
		if (!waiting.remove(completed)) {
			return;
		}
		Instant now = Instant.now();
		boolean heardAlone;
		try {
			List<Meeting> others = otherMeetingsInTheRoom(completed);
			Optional<Instant> next = others.stream()
					.map(Meeting::getScheduledAt)
					.filter(start -> start.isAfter(completed.startsAt()) && !start.isAfter(now.plus(JOIN_LEAD)))
					.min(Comparator.naturalOrder());
			if (next.isPresent() && botSentSince(completed, next.get().minus(JOIN_LEAD))) {
				log.warn("Room {} already has a later meeting's bot; no notes for {}", completed.nativeMeetingId(),
						completed.meetingIds());
				return;
			}
			// One bot can hear two sessions back to back, and one team's words must not reach the other's notebook.
			heardAlone = next.filter(start -> !start.isAfter(now)).isEmpty()
					&& botSentSince(completed,
							completed.botSentAt().minus(MeetingTranscriptBotWatchdog.SEND_CLOCK_SKEW));
			if (others.stream().noneMatch(other -> isBeingRecorded(other, now))) {
				assistantService.stopBot(completed.platform(), completed.nativeMeetingId());
			}
		} catch (RuntimeException error) {
			boolean tryAgain = now.isBefore(completed.startsAt().plus(RETRY_WINDOW));
			if (tryAgain) {
				waiting.add(completed);
			}
			log.warn("Could not stop the bot of completed meetings {}; {}: {}", completed.meetingIds(),
					tryAgain ? "trying again next tick" : "giving up", error.getMessage());
			return;
		}
		if (heardAlone) {
			finish(completed.meetingIds(), completed.platform(), completed.nativeMeetingId());
		} else {
			log.warn("The bot in {} also heard another meeting, or never came; no notes for {}",
					completed.nativeMeetingId(), completed.meetingIds());
		}
	}

	private boolean botSentSince(RecordingCompletedEvent completed, Instant since) {
		return assistantService.hadBotSince(completed.platform(), completed.nativeMeetingId(), since);
	}

	/** Mentors reuse one room, so an earlier or a later session may be in it too. */
	private List<Meeting> otherMeetingsInTheRoom(RecordingCompletedEvent completed) {
		return meetingRepository.findByMeetLinkContainingIgnoreCase(completed.nativeMeetingId()).stream()
				.filter(meeting -> completed.nativeMeetingId().equalsIgnoreCase(MeetingRooms.nativeMeetingId(meeting)))
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED)
				.filter(meeting -> !completed.meetingIds().contains(meeting.getId()))
				.toList();
	}

	private static boolean isBeingRecorded(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED && meeting.getBotDispatchedAt() != null
				&& MeetingRooms.withinBotWindow(meeting, now);
	}

	private void finish(List<UUID> stopped, String platform, String nativeMeetingId) {
		finisher.finishLater(stopped, platform, nativeMeetingId, TranscriptBotConstants.FLUSH_WAIT);
	}
}
