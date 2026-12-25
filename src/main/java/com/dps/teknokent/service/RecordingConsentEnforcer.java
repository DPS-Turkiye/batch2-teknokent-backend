package com.dps.teknokent.service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.dps.teknokent.repository.MeetingRepository;

import lombok.extern.slf4j.Slf4j;

/** Asks the participants of meetings with the assistant on, and takes the bot out of a room where someone disagrees. */
@Slf4j
@Component
public class RecordingConsentEnforcer {

	private final RecordingConsentService consentService;
	private final AssistantService assistantService;
	private final MeetingRepository meetingRepository;
	private final Executor background;

	public RecordingConsentEnforcer(RecordingConsentService consentService, AssistantService assistantService,
			MeetingRepository meetingRepository, @Qualifier("recordingRecallExecutor") Executor background) {
		this.consentService = consentService;
		this.assistantService = assistantService;
		this.meetingRepository = meetingRepository;
		this.background = background;
	}

	/** On every tick rather than where a meeting is saved, so a moved meeting or a new team member is asked too. */
	public void askParticipants(Instant now) {
		List<UUID> meetings;
		try {
			meetings = consentService.meetingsToAskAbout(now);
		} catch (RuntimeException error) {
			log.warn("Could not look up whom to ask about the meeting assistant; trying again next tick", error);
			return;
		}
		for (UUID meetingId : meetings) {
			try {
				consentService.askWhoWasNotAsked(meetingId);
			} catch (RuntimeException error) {
				log.warn("Could not ask the participants of meeting {} about the assistant", meetingId, error);
			}
		}
	}

	/** Every running bot, however it got in: a later meeting in its room may be one whose people did not agree. */
	public void recallBotsWithoutConsent(Instant now) {
		if (!consentService.isWatching(now)) {
			return;
		}
		Set<String> running;
		try {
			running = assistantService.runningBotKeys().orElse(Set.of());
		} catch (RuntimeException error) {
			log.warn("Could not read the running bots to check their consent: {}", error.getMessage());
			return;
		}
		for (String key : running) {
			int split = key.indexOf(':');
			if (split > 0) {
				recallIfBlocked(key.substring(0, split), key.substring(split + 1), now);
			}
		}
	}

	/** At once and off the request's thread; when the provider fails, the next tick tries again. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	public void onConsentChanged(RecordingConsentChangedEvent changed) {
		background.execute(() -> recallIfBlocked(changed.platform(), changed.nativeMeetingId(), Instant.now()));
	}

	private void recallIfBlocked(String platform, String nativeMeetingId, Instant now) {
		try {
			List<UUID> blocked = consentService.blockedMeetings(nativeMeetingId, now);
			if (blocked.isEmpty()) {
				return;
			}
			// First, so a provider that fails to stop the bot does not leave what it hears readable.
			meetingRepository.markRecordingBlocked(blocked, now);
			assistantService.stopBot(platform, nativeMeetingId);
			// No longer sent, so nobody takes the bot's leaving for the meeting's end, and the dispatcher sends it
			// again if everyone agrees after all.
			meetingRepository.clearBotDispatched(blocked, now);
			log.info("Took the bot out of {}: not everyone agrees to the recording", nativeMeetingId);
		} catch (RuntimeException error) {
			log.warn("Could not take the bot out of {}; trying again next tick: {}", nativeMeetingId,
					error.getMessage());
		}
	}
}
