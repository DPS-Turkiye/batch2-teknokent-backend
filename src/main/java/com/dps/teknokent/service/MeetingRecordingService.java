package com.dps.teknokent.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Ends a meeting's recording when people say the meeting is over, rather than waiting for the room to fall silent. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MeetingRecordingService {

	private final DomainLookupService domainLookupService;
	private final AssistantService assistantService;
	private final MeetingService meetingService;
	private final MeetingRecordingFinisher finisher;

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

	private void finish(List<UUID> stopped, String platform, String nativeMeetingId) {
		finisher.finishLater(stopped, platform, nativeMeetingId, TranscriptBotConstants.FLUSH_WAIT);
	}
}
