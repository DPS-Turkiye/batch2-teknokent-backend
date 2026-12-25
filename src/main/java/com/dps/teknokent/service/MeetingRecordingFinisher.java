package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.AiFeature;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MeetingReportResponse;
import com.dps.teknokent.dto.responses.TranscriptResponse;
import com.dps.teknokent.dto.responses.TranscriptSegmentResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

/**
 * What follows a recorded meeting's end: its transcript, then its report, then a note to the mentor and the team
 * that both are in the meeting's notebook. The note carries only the link; the content stays behind the sign-in.
 */
@Slf4j
@Service
public class MeetingRecordingFinisher {

	/** Reads of a just-stopped bot's transcript before what there is gets stored. */
	private static final int TRANSCRIPT_READS = 3;
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);

	private final AssistantService assistantService;
	private final MeetingAssistantShareService shareService;
	private final TranscriptCleanupService transcriptCleanupService;
	private final AiFeatures aiFeatures;
	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationService notificationService;
	private final RecordingConsentService consentService;
	private final Executor reportExecutor;
	private final TransactionTemplate reading;
	private final TransactionTemplate writing;

	public MeetingRecordingFinisher(AssistantService assistantService, MeetingAssistantShareService shareService,
			TranscriptCleanupService transcriptCleanupService, AiFeatures aiFeatures,
			MeetingRepository meetingRepository, AppUserRepository appUserRepository,
			NotificationService notificationService, RecordingConsentService consentService,
			@Qualifier("aiTaskExecutor") Executor reportExecutor,
			PlatformTransactionManager transactionManager) {
		this.assistantService = assistantService;
		this.shareService = shareService;
		this.transcriptCleanupService = transcriptCleanupService;
		this.aiFeatures = aiFeatures;
		this.meetingRepository = meetingRepository;
		this.appUserRepository = appUserRepository;
		this.notificationService = notificationService;
		this.consentService = consentService;
		this.reportExecutor = reportExecutor;
		this.reading = new TransactionTemplate(transactionManager);
		this.reading.setReadOnly(true);
		this.writing = new TransactionTemplate(transactionManager);
	}

	/**
	 * Off the caller's thread: the report is an AI call of up to a minute. {@code flushWait} is for a bot that was
	 * just stopped: the provider may still be writing its last words, so the transcript is read only once it stops
	 * growing. The task is queued at once, so a shutdown waits for it rather than dropping it on a timer.
	 */
	public void finishLater(List<UUID> meetingIds, String platform, String nativeMeetingId, Duration flushWait) {
		if (meetingIds.isEmpty()) {
			return;
		}
		reportExecutor.execute(() -> {
			List<UUID> entitled = notHidden(withoutMeetingsInAnotherTeamsRoom(meetingIds));
			if (!entitled.isEmpty()) {
				finish(entitled, platform, nativeMeetingId, flushWait);
			}
		});
	}

	/** Meetings that start together are one session; sessions that shared the bot each get their own part. */
	void finish(List<UUID> meetingIds, String platform, String nativeMeetingId, Duration flushWait) {
		Map<Instant, List<UUID>> sessions = new TreeMap<>();
		for (Meeting meeting : meetingRepository.findAllById(meetingIds)) {
			sessions.computeIfAbsent(meeting.getScheduledAt(), start -> new ArrayList<>()).add(meeting.getId());
		}
		sessions.forEach((startsAt, ids) -> {
			try {
				finishSession(ids, nativeMeetingId, flushWait, () -> assistantService.getTranscript(platform,
						nativeMeetingId,
						RecordingPart.of(startsAt, nativeMeetingId, meetingRepository, Instant.now())));
			} catch (RuntimeException error) {
				log.warn("Could not finish the notes of meetings {}", ids, error);
			}
		});
	}

	private void finishSession(List<UUID> sessionIds, String nativeMeetingId, Duration flushWait,
			Supplier<TranscriptResponse> recording) {
		List<TranscriptSegmentResponse> raw = flushWait.isZero() || flushWait.isNegative()
				? readTranscript(recording, nativeMeetingId)
				: settledTranscript(recording, nativeMeetingId, flushWait);
		if (raw == null || raw.isEmpty()) {
			return;
		}
		// Someone may have withdrawn while the transcript was settling; then the AI does not get it either.
		List<UUID> meetingIds = notHidden(sessionIds);
		if (meetingIds.isEmpty()) {
			return;
		}
		List<TranscriptSegmentResponse> segments = transcriptCleanupService.clean(raw);
		boolean stored = false;
		// Each meeting of a session on its own, so one that cannot be written does not cost the others theirs.
		for (UUID meetingId : meetingIds) {
			try {
				stored |= shareService.storeGeneratedTranscript(meetingId, segments);
			} catch (RuntimeException error) {
				log.warn("Could not store the transcript of meeting {}: {}", meetingId, error.getMessage());
			}
		}
		// Asked again before the second AI call: the cleanup takes long enough for a withdrawal.
		if (segments.isEmpty() || notHidden(meetingIds).isEmpty()) {
			return;
		}
		if (aiFeatures.isEnabled(AiFeature.MEETING_REPORT)) {
			try {
				MeetingReportResponse report = assistantService.generateMeetingReport(segments);
				for (UUID meetingId : meetingIds) {
					try {
						stored |= shareService.storeGeneratedReport(meetingId, report);
					} catch (RuntimeException error) {
						log.warn("Could not store the report of meeting {}: {}", meetingId, error.getMessage());
					}
				}
			} catch (RuntimeException error) {
				log.warn("Could not write the report for {}: {}", nativeMeetingId, error.getMessage());
			}
		} else {
			log.debug("Meeting reports are switched off; kept only the transcript for {}", nativeMeetingId);
		}
		// Only the run that stored something tells people, so a second close of the same room says nothing again.
		if (stored) {
			notifyNotesReady(meetingIds);
		}
	}

	private List<UUID> notHidden(List<UUID> meetingIds) {
		return meetingIds.stream().filter(id -> !consentService.isHidden(id)).toList();
	}

	/** The provider's segments, or null when it could not be read. */
	private @Nullable List<TranscriptSegmentResponse> readTranscript(Supplier<TranscriptResponse> recording,
			String nativeMeetingId) {
		try {
			return recording.get().segments();
		} catch (RuntimeException error) {
			log.warn("Could not read the transcript for {}: {}", nativeMeetingId, error.getMessage());
			return null;
		}
	}

	/**
	 * Reads after {@code wait}, then again until two reads have the same length, at most {@link #TRANSCRIPT_READS}
	 * times. A transcript is stored once and never topped up, so a read taken while words are still arriving would
	 * cut its end for good. An empty or failed read is tried again too.
	 */
	private @Nullable List<TranscriptSegmentResponse> settledTranscript(Supplier<TranscriptResponse> recording,
			String nativeMeetingId,
			Duration wait) {
		List<TranscriptSegmentResponse> latest = null;
		for (int read = 0; read < TRANSCRIPT_READS; read++) {
			if (!pause(read == 0 ? wait : wait.dividedBy(2))) {
				break;
			}
			List<TranscriptSegmentResponse> now = readTranscript(recording, nativeMeetingId);
			boolean settled = now != null && !now.isEmpty() && latest != null && latest.size() == now.size();
			if (now != null && (latest == null || now.size() >= latest.size())) {
				latest = now;
			}
			if (settled) {
				break;
			}
		}
		return latest;
	}

	private static boolean pause(Duration wait) {
		try {
			Thread.sleep(wait);
			return true;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** The bot's leaving closes every meeting in the room; one that only borrowed the room gets no notes. */
	private List<UUID> withoutMeetingsInAnotherTeamsRoom(List<UUID> meetingIds) {
		List<UUID> borrowing = meetingRepository.findAllById(meetingIds).stream()
				.filter(meeting -> MeetingRooms.isInAnotherTeamsRoom(meeting, meetingRepository))
				.map(Meeting::getId)
				.toList();
		return meetingIds.stream().filter(id -> !borrowing.contains(id)).toList();
	}

	/** One note per person: a session's mentor hears once, each team once, each about its own notebook. */
	private void notifyNotesReady(List<UUID> meetingIds) {
		List<Note> notes = reading.execute(status -> notesFor(meetingIds));
		for (Note note : notes == null ? List.<Note>of() : notes) {
			try {
				writing.executeWithoutResult(status -> appUserRepository.findById(note.readerId())
						.ifPresent(reader -> notificationService.createAndMail(
								reader,
								NotificationCategory.GENERAL,
								Texts.get(reader, "notification.meetingNotesReady.title"),
								Texts.get(reader, "notification.meetingNotesReady.body", note.otherSide(),
										WHEN.format(note.startsAt())),
								"/notes/" + note.meetingId())));
			} catch (RuntimeException failure) {
				log.warn("Could not tell user {} that meeting {}'s notes are ready", note.readerId(),
						note.meetingId(), failure);
			}
		}
	}

	private record Note(UUID readerId, UUID meetingId, String otherSide, Instant startsAt) {
	}

	private List<Note> notesFor(List<UUID> meetingIds) {
		List<Meeting> meetings = meetingRepository.findAllById(meetingIds);
		Set<UUID> teams = new HashSet<>();
		for (Meeting meeting : meetings) {
			teams.add(meeting.getOrganization().getId());
		}
		Map<UUID, List<AppUser>> menteesByTeam = new LinkedHashMap<>();
		for (AppUser user : appUserRepository.findByOrganizationIdInOrderByFullNameAsc(teams)) {
			// Only an approved account can open the notebook the note points to.
			if (user.getOrganization() != null && user.has(UserRole.MENTEE)
					&& user.getStatus() == UserAccountStatus.APPROVED) {
				menteesByTeam.computeIfAbsent(user.getOrganization().getId(), id -> new ArrayList<>()).add(user);
			}
		}
		List<Note> notes = new ArrayList<>();
		Set<UUID> told = new HashSet<>();
		for (Meeting meeting : meetings) {
			AppUser mentor = meeting.getMentor();
			if (mentor != null && told.add(mentor.getId())) {
				notes.add(new Note(mentor.getId(), meeting.getId(), meeting.getOrganization().getName(),
						meeting.getScheduledAt()));
			}
			String mentorName = mentor == null ? "" : mentor.getFullName();
			for (AppUser mentee : menteesByTeam.getOrDefault(meeting.getOrganization().getId(), List.of())) {
				if (told.add(mentee.getId())) {
					notes.add(new Note(mentee.getId(), meeting.getId(), mentorName, meeting.getScheduledAt()));
				}
			}
		}
		return notes;
	}
}
