package com.dps.teknokent.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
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
		String platform = completed.platform();
		String nativeMeetingId = completed.nativeMeetingId();
		try {
			Optional<Instant> nextSent = otherSessionsBotSentAt(nativeMeetingId);
			if (nextSent.isEmpty()) {
				assistantService.stopBot(platform, nativeMeetingId);
			} else if (assistantService.hadBotSince(platform, nativeMeetingId,
					nextSent.get().minus(MeetingTranscriptBotWatchdog.SEND_CLOCK_SKEW))) {
				// The provider reads a room's latest bot only, and that one never heard the completed meeting.
				log.warn("Room {} already has the next meeting's bot; no transcript for {}", nativeMeetingId,
						completed.meetingIds());
				return;
			}
		} catch (RuntimeException error) {
			waiting.add(completed);
			log.warn("Could not stop the bot of completed meetings {}; trying again next tick: {}",
					completed.meetingIds(), error.getMessage());
			return;
		}
		finish(completed.meetingIds(), platform, nativeMeetingId);
	}

	/**
	 * When the bot was sent for another session that is on in this room now. Mentors reuse one room, so completing an
	 * earlier meeting must not cut the recording of the one after it. The completed session's own copies are closed.
	 */
	private Optional<Instant> otherSessionsBotSentAt(String nativeMeetingId) {
		Instant now = Instant.now();
		return meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, nativeMeetingId)
				.stream()
				.filter(meeting -> nativeMeetingId.equalsIgnoreCase(MeetingRooms.nativeMeetingId(meeting)))
				.filter(meeting -> MeetingRooms.withinBotWindow(meeting, now))
				.map(Meeting::getBotDispatchedAt)
				.filter(Objects::nonNull)
				.min(Comparator.naturalOrder());
	}

	private void finish(List<UUID> stopped, String platform, String nativeMeetingId) {
		finisher.finishLater(stopped, platform, nativeMeetingId, TranscriptBotConstants.FLUSH_WAIT);
	}
}
