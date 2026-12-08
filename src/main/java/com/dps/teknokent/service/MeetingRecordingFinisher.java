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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.AiFeature;
import com.dps.teknokent.domain.NotificationCategory;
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

	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);

	private final AssistantService assistantService;
	private final MeetingAssistantShareService shareService;
	private final TranscriptCleanupService transcriptCleanupService;
	private final AiFeatures aiFeatures;
	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationService notificationService;
	private final Executor reportExecutor;
	private final TransactionTemplate reading;
	private final TransactionTemplate writing;

	public MeetingRecordingFinisher(AssistantService assistantService, MeetingAssistantShareService shareService,
			TranscriptCleanupService transcriptCleanupService, AiFeatures aiFeatures,
			MeetingRepository meetingRepository, AppUserRepository appUserRepository,
			NotificationService notificationService, @Qualifier("aiTaskExecutor") Executor reportExecutor,
			PlatformTransactionManager transactionManager) {
		this.assistantService = assistantService;
		this.shareService = shareService;
		this.transcriptCleanupService = transcriptCleanupService;
		this.aiFeatures = aiFeatures;
		this.meetingRepository = meetingRepository;
		this.appUserRepository = appUserRepository;
		this.notificationService = notificationService;
		this.reportExecutor = reportExecutor;
		this.reading = new TransactionTemplate(transactionManager);
		this.reading.setReadOnly(true);
		this.writing = new TransactionTemplate(transactionManager);
	}

	/**
	 * Off the caller's thread: the report is an AI call of up to a minute. {@code flushWait} gives the provider time
	 * to write the last words of a bot that was just stopped before the transcript is read.
	 */
	public void finishLater(List<UUID> meetingIds, String platform, String nativeMeetingId, Duration flushWait) {
		if (meetingIds.isEmpty()) {
			return;
		}
		Runnable finish = () -> finish(meetingIds, platform, nativeMeetingId);
		Executor executor = flushWait.isZero() || flushWait.isNegative()
				? reportExecutor
				: CompletableFuture.delayedExecutor(flushWait.toMillis(), TimeUnit.MILLISECONDS, reportExecutor);
		executor.execute(finish);
	}

	void finish(List<UUID> meetingIds, String platform, String nativeMeetingId) {
		List<TranscriptSegmentResponse> segments = List.of();
		boolean stored = false;
		try {
			TranscriptResponse transcript = assistantService.getTranscript(platform, nativeMeetingId);
			segments = transcript.segments().isEmpty()
					? List.of()
					: transcriptCleanupService.clean(transcript.segments());
			for (UUID meetingId : meetingIds) {
				stored |= shareService.storeGeneratedTranscript(meetingId, segments);
			}
		} catch (RuntimeException error) {
			log.warn("Could not store the transcript for {}: {}", nativeMeetingId, error.getMessage());
		}
		if (segments.isEmpty()) {
			return;
		}
		if (aiFeatures.isEnabled(AiFeature.MEETING_REPORT)) {
			try {
				MeetingReportResponse report = assistantService.generateMeetingReport(segments);
				for (UUID meetingId : meetingIds) {
					stored |= shareService.storeGeneratedReport(meetingId, report);
				}
			} catch (RuntimeException error) {
				log.warn("Could not store the report for {}: {}", nativeMeetingId, error.getMessage());
			}
		} else {
			log.debug("Meeting reports are switched off; kept only the transcript for {}", nativeMeetingId);
		}
		// Only the run that stored something tells people, so a second close of the same room says nothing again.
		if (stored) {
			notifyNotesReady(meetingIds);
		}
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
			if (user.getOrganization() != null && user.has(UserRole.MENTEE)) {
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
