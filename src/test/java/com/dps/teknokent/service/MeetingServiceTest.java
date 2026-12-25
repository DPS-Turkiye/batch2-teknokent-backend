package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CancelMeetingRequest;
import com.dps.teknokent.dto.requests.CreateMeetingBatchRequest;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.InviteMeetingGuestRequest;
import com.dps.teknokent.dto.requests.LogMeetingRequest;
import com.dps.teknokent.dto.requests.MeetingRecipient;
import com.dps.teknokent.dto.requests.SubmitMeetingFeedbackRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingRemovalResponse;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;

@ExtendWith(MockitoExtension.class)
class MeetingServiceTest {

	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private MeetingFeedbackRepository meetingFeedbackRepository;
	@Mock
	private AppUserRepository appUserRepository;
	@Mock
	private NotificationService notificationService;
	@Mock
	private DocumentRequestService documentRequestService;

	@Mock
	private ApplicationEventPublisher eventPublisher;
	@Mock
	private MentorMeetingTargets mentorMeetingTargets;
	@Mock
	private StartupAccessService startupAccessService;
	@Mock
	private MentorshipRequestClosureService requestClosureService;

	private MeetingService meetingService;

	private final UUID mentorId = UUID.randomUUID();
	private final UUID otherMentorId = UUID.randomUUID();
	private final UUID organizationId = UUID.randomUUID();
	private final UUID requestId = UUID.randomUUID();

	@Mock
	private RecordingConsentService consentService;

	@BeforeEach
	void setUp() {
		meetingService = new MeetingService(
				meetingRepository,
				mentorshipRequestRepository,
				domainLookupService,
				meetingFeedbackRepository,
				appUserRepository,
				notificationService,
				documentRequestService,
				new TranscriptBotCapacityService(meetingRepository, 2),
				new MentorCalendarGuard(meetingRepository, appUserRepository),
				eventPublisher,
				mentorMeetingTargets,
				startupAccessService,
				requestClosureService,
				consentService);
		lenient().when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(any()))
				.thenReturn(List.of());
	}

	private AppUser mentor(UUID id) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setRole(UserRole.MENTOR);
		return user;
	}

	private Meeting heldCandidate(UUID mentor, Instant at, String meetLink, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor(mentor));
		meeting.setOrganization(organization());
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(60);
		meeting.setMeetLink(meetLink);
		meeting.setStatus(status);
		return meeting;
	}

	@Test
	void confirmHeldCoversTheGroupSessionButNotACancelledSeat() {
		Instant at = Instant.now().minus(2, ChronoUnit.HOURS);
		Meeting meeting = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		Meeting otherTeam = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		Meeting cancelledSeat = heldCandidate(mentorId, at, null, MeetingStatus.CANCELLED);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMentorIdAndScheduledAt(mentorId, at))
				.thenReturn(List.of(meeting, otherTeam, cancelledSeat));

		MeetingResponse response = meetingService.confirmHeld(meeting.getId(), mentorId, true);

		assertThat(response.heldConfirmedAt()).isNotNull();
		assertThat(otherTeam.getHeldConfirmedAt()).isEqualTo(meeting.getHeldConfirmedAt());
		assertThat(cancelledSeat.getHeldConfirmedAt()).isNull();
	}

	@Test
	void marksThatTheTeamDidNotComeAndDropsTheHeldConfirmation() {
		Meeting meeting = startedMeeting();
		meeting.setHeldConfirmedAt(Instant.now());

		MeetingResponse response = meetingService.markNoShow(meeting.getId(), mentorId, "  Haber vermedi  ");

		assertThat(response.noShowAt()).isNotNull();
		assertThat(response.heldConfirmedAt()).isNull();
		assertThat(meeting.getNoShowNote()).isEqualTo("Haber vermedi");
		assertThat(meeting.didNotTakePlace()).isTrue();
	}

	@Test
	void undoingTheNoShowAlsoDropsItsNote() {
		Meeting meeting = startedMeeting();
		meeting.markNoShow(Instant.now(), "Haber vermedi");

		MeetingResponse response = meetingService.undoNoShow(meeting.getId(), mentorId);

		assertThat(response.noShowAt()).isNull();
		assertThat(meeting.getNoShowNote()).isNull();
		assertThat(meeting.didNotTakePlace()).isFalse();
	}

	@Test
	void onlyTheMeetingsMentorMarksOrUndoesANoShow() {
		Meeting meeting = startedMeeting();
		UUID someoneElse = UUID.randomUUID();

		assertThatThrownBy(() -> meetingService.markNoShow(meeting.getId(), someoneElse, null))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> meetingService.undoNoShow(meeting.getId(), someoneElse))
				.isInstanceOf(InvalidRequestException.class);
		assertThat(meeting.getNoShowAt()).isNull();
	}

	@Test
	void refusesANoShowBeforeTheMeetingStartsAndOnACancelledOne() {
		Meeting upcoming = heldCandidate(mentorId, Instant.now().plus(1, ChronoUnit.HOURS), null,
				MeetingStatus.SCHEDULED);
		Meeting cancelled = heldCandidate(mentorId, Instant.now().minus(1, ChronoUnit.HOURS), null,
				MeetingStatus.CANCELLED);
		when(meetingRepository.findById(upcoming.getId())).thenReturn(Optional.of(upcoming));
		when(meetingRepository.findById(cancelled.getId())).thenReturn(Optional.of(cancelled));

		assertThatThrownBy(() -> meetingService.markNoShow(upcoming.getId(), mentorId, null))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> meetingService.markNoShow(cancelled.getId(), mentorId, null))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void refusesANoShowOnAMeetingTheMentorAlreadyEvaluated() {
		Meeting meeting = startedMeeting();
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meeting.getId(), mentorId))
				.thenReturn(Optional.of(new MeetingFeedback()));

		assertThatThrownBy(() -> meetingService.markNoShow(meeting.getId(), mentorId, null))
				.isInstanceOf(ConflictException.class);
		assertThat(meeting.getNoShowAt()).isNull();
	}

	@Test
	void theMentorCannotEvaluateAMeetingMarkedAsNoShow() {
		Meeting meeting = heldCandidate(mentorId, Instant.now().minus(2, ChronoUnit.HOURS), null,
				MeetingStatus.SCHEDULED);
		meeting.markNoShow(Instant.now(), null);
		AppUser mentor = meeting.getMentor();
		when(domainLookupService.requireMeeting(meeting.getId())).thenReturn(meeting);
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);

		assertThatThrownBy(() -> meetingService.submitFeedback(meeting.getId(), mentorId,
				new SubmitMeetingFeedbackRequest(List.of(3, 3), List.of())))
				.isInstanceOf(ConflictException.class);
		verify(meetingFeedbackRepository, never()).saveAndFlush(any());
	}

	@Test
	void confirmingAGroupSessionKeepsAnotherTeamsNoShowAndTakesBackThisOnes() {
		Instant at = Instant.now().minus(2, ChronoUnit.HOURS);
		Meeting meeting = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		meeting.markNoShow(at, "yanlışlıkla");
		Meeting absentTeam = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		absentTeam.markNoShow(at, null);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMentorIdAndScheduledAt(mentorId, at)).thenReturn(List.of(meeting, absentTeam));

		MeetingResponse response = meetingService.confirmHeld(meeting.getId(), mentorId, true);

		assertThat(response.heldConfirmedAt()).isNotNull();
		assertThat(response.noShowAt()).isNull();
		assertThat(absentTeam.getHeldConfirmedAt()).isNull();
		assertThat(absentTeam.getNoShowAt()).isNotNull();
	}

	private Meeting startedMeeting() {
		Meeting meeting = heldCandidate(mentorId, Instant.now().minus(2, ChronoUnit.HOURS), null,
				MeetingStatus.SCHEDULED);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		lenient().when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);
		return meeting;
	}

	@Test
	void confirmHeldLeavesOlderMeetingsOnTheSameMeetLinkAlone() {
		String link = "https://meet.google.com/abc-defg-hij";
		Instant at = Instant.now().minus(1, ChronoUnit.HOURS);
		Meeting meeting = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		Meeting lastWeek = heldCandidate(mentorId, at.minus(7, ChronoUnit.DAYS), link, MeetingStatus.SCHEDULED);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij"))
				.thenReturn(List.of(meeting, lastWeek));
		when(meetingRepository.findByMeetLinkAndScheduledAt(link, at)).thenReturn(List.of(meeting));

		meetingService.confirmHeld(meeting.getId(), mentorId, true);

		assertThat(meeting.getHeldConfirmedAt()).isNotNull();
		assertThat(lastWeek.getHeldConfirmedAt()).isNull();
	}

	@Test
	void confirmingHeldChecksTheAchievementsOfTheMentorAndOfMenteesWhoAlreadyGaveFeedback() {
		Instant at = Instant.now().minus(2, ChronoUnit.HOURS);
		Meeting meeting = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		UUID menteeId = UUID.randomUUID();
		MeetingFeedback earlier = new MeetingFeedback();
		earlier.setAuthor(namedUser(menteeId, "Ece Öğrenci", UserRole.MENTEE));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMentorIdAndScheduledAt(mentorId, at)).thenReturn(List.of(meeting));
		when(meetingFeedbackRepository.findByMeetingIdInAndAuthorRole(List.of(meeting.getId()), UserRole.MENTEE))
				.thenReturn(List.of(earlier));

		meetingService.confirmHeld(meeting.getId(), mentorId, true);

		verify(eventPublisher).publishEvent(new AchievementsMayChangeEvent(Set.of(mentorId, menteeId)));
	}

	@Test
	void undoingHeldChecksNoAchievements() {
		Instant at = Instant.now().minus(1, ChronoUnit.DAYS);
		Meeting meeting = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		meeting.setHeldConfirmedAt(at);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMentorIdAndScheduledAt(mentorId, at)).thenReturn(List.of(meeting));

		meetingService.confirmHeld(meeting.getId(), mentorId, false);

		verify(eventPublisher, never()).publishEvent(any(Object.class));
	}

	@Test
	void confirmHeldUndoClearsTheConfirmation() {
		Instant at = Instant.now().minus(1, ChronoUnit.DAYS);
		Meeting meeting = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		meeting.setHeldConfirmedAt(at);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMentorIdAndScheduledAt(mentorId, at)).thenReturn(List.of(meeting));

		assertThat(meetingService.confirmHeld(meeting.getId(), mentorId, false).heldConfirmedAt()).isNull();
	}

	@Test
	void confirmHeldRefusesAnotherMentorAFutureMeetingAndACancelledOne() {
		Meeting past = heldCandidate(mentorId, Instant.now().minus(1, ChronoUnit.HOURS), null, MeetingStatus.SCHEDULED);
		Meeting future = heldCandidate(mentorId, Instant.now().plus(1, ChronoUnit.HOURS), null,
				MeetingStatus.SCHEDULED);
		Meeting cancelled = heldCandidate(mentorId, Instant.now().minus(1, ChronoUnit.HOURS), null,
				MeetingStatus.CANCELLED);
		when(meetingRepository.findById(past.getId())).thenReturn(Optional.of(past));
		when(meetingRepository.findById(future.getId())).thenReturn(Optional.of(future));
		when(meetingRepository.findById(cancelled.getId())).thenReturn(Optional.of(cancelled));

		assertThatThrownBy(() -> meetingService.confirmHeld(past.getId(), otherMentorId, true))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> meetingService.confirmHeld(future.getId(), mentorId, true))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> meetingService.confirmHeld(cancelled.getId(), mentorId, true))
				.isInstanceOf(InvalidRequestException.class);
		verify(meetingRepository, never()).saveAll(any());
	}

	private Organization organization() {
		Organization organization = new Organization();
		organization.setId(organizationId);
		return organization;
	}

	private MentorshipRequest acceptedRequest() {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(requestId);
		request.setMentor(mentor(mentorId));
		request.setOrganization(organization());
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return request;
	}

	private void recordingBotsBusyAt(Instant at) {
		Meeting first = new Meeting();
		first.setScheduledAt(at);
		first.setDurationMinutes(60);
		first.setMeetLink("https://meet.google.com/busy-one");
		Meeting second = new Meeting();
		second.setScheduledAt(at);
		second.setDurationMinutes(60);
		second.setMeetLink("https://meet.google.com/busy-two");
		when(meetingRepository.findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(
				eq(MeetingStatus.SCHEDULED), any(), any())).thenReturn(List.of(first, second));
	}

	private LogMeetingRequest recordedLogRequest(Instant at, String notes) {
		return new LogMeetingRequest(
				mentorId, at, 45, null, notes, null, MeetingStatus.SCHEDULED, "https://meet.google.com/abc-defg-hij",
				true);
	}

	@Test
	void logMeetingRefusesToRecordAMeetingAsCompletedBeforeItStarts() {
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));
		LogMeetingRequest early = new LogMeetingRequest(mentorId, Instant.now().plus(1, ChronoUnit.DAYS), 45, null,
				null, null, MeetingStatus.COMPLETED, null, false);

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, early))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage("Görüşme ancak başlama saatinden sonra tamamlandı olarak işaretlenebilir.");
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void logMeetingRefusesARecordedMeetingWhenEveryBotIsBusy() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.empty());
		recordingBotsBusyAt(at);

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, recordedLogRequest(at, null)))
				.isInstanceOf(ConflictException.class);
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void logMeetingRefusesATimeThatOverlapsAnotherOfTheMentorsMeetings() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		Meeting other = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), mentorId, "Başka ekip",
				MeetingStatus.SCHEDULED, 45);
		other.setScheduledAt(at.minus(30, ChronoUnit.MINUTES));
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.empty());
		when(meetingRepository.findByMentorIdInAndStatusAndScheduledAtBetween(eq(List.of(mentorId)),
				eq(MeetingStatus.SCHEDULED), any(), any())).thenReturn(List.of(other));

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, new LogMeetingRequest(mentorId, at, 45, null,
				null, null, MeetingStatus.SCHEDULED, null, false)))
				.isInstanceOf(ConflictException.class)
				.hasMessageStartingWith("Bu saatte mentorun başka bir planlı görüşmesi var");
		verify(appUserRepository).findByIdForUpdate(mentorId);
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void logMeetingDoesNotCheckTheMentorsCalendarWhenOnlyTheNotesChange() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		MentorshipRequest request = acceptedRequest();
		Meeting existing = Meeting.forLoggedEntry(request, at, 45, null, null, null, MeetingStatus.SCHEDULED, null,
				false);
		existing.setId(UUID.randomUUID());
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.of(existing));
		when(meetingRepository.saveAndFlush(existing)).thenReturn(existing);

		meetingService.logMeeting(requestId, new LogMeetingRequest(mentorId, at, 45, null, "Not", null,
				MeetingStatus.SCHEDULED, null, false));

		verify(appUserRepository, never()).findByIdForUpdate(any());
	}

	@Test
	void logMeetingKeepsTheTimeOfAMeetingWithAWithdrawnRecording() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		MentorshipRequest request = acceptedRequest();
		Meeting existing = Meeting.forLoggedEntry(request, at, 45, null, null, null, MeetingStatus.SCHEDULED, null,
				false);
		ReflectionTestUtils.setField(existing, "recordingWithdrawnAt", at);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, new LogMeetingRequest(mentorId,
				at.plusSeconds(3600), 45, null, null, null, MeetingStatus.SCHEDULED, null, false)))
				.isInstanceOf(ConflictException.class);

		assertThat(existing.getScheduledAt()).isEqualTo(at);
	}

	@Test
	void logMeetingLetsNotesBeEditedOnAnAlreadyBookedRecordingInAFullSlot() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		MentorshipRequest request = acceptedRequest();
		Meeting existing = Meeting.forLoggedEntry(
				request, at, 45, null, null, null, MeetingStatus.SCHEDULED, "https://meet.google.com/abc-defg-hij",
				true);
		existing.setId(UUID.randomUUID());
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.of(existing));
		when(meetingRepository.saveAndFlush(existing)).thenReturn(existing);

		MeetingResponse response = meetingService.logMeeting(requestId, recordedLogRequest(at, "Yeni not"));

		assertThat(response.notes()).isEqualTo("Yeni not");
		verify(meetingRepository, never()).findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(any(), any(),
				any());
	}

	private Meeting recordedNow(MentorshipRequest request, Instant at) {
		Meeting meeting = Meeting.forLoggedEntry(request, at, 45, null, null, null, MeetingStatus.SCHEDULED,
				"https://meet.google.com/abc-defg-hij", true);
		meeting.setId(UUID.randomUUID());
		meeting.setBotDispatchedAt(at.minus(2, ChronoUnit.MINUTES));
		return meeting;
	}

	private void saving(Meeting meeting) {
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);
	}

	private static UpdateMeetingRequest completedWithLink(String meetLink) {
		return new UpdateMeetingRequest(null, null, MeetingStatus.COMPLETED, null, meetLink, null);
	}

	@Test
	void loggingARecordedGroupSessionAsCompletedEndsEveryOpenCopyWithTheirOneBot() {
		Instant at = Instant.now().minus(30, ChronoUnit.MINUTES);
		MentorshipRequest request = acceptedRequest();
		Meeting meeting = recordedNow(request, at);
		Meeting otherTeam = recordedNow(request, at);
		Meeting cancelledSeat = recordedNow(request, at);
		cancelledSeat.setStatus(MeetingStatus.CANCELLED);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij"))
				.thenReturn(List.of(meeting, otherTeam, cancelledSeat));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		meetingService.logMeeting(requestId, new LogMeetingRequest(mentorId, at, 45, null, null, null,
				MeetingStatus.COMPLETED, null, null));

		assertThat(otherTeam.getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(cancelledSeat.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		verify(eventPublisher).publishEvent(new RecordingCompletedEvent("google_meet", "abc-defg-hij", at,
				List.of(meeting.getId(), otherTeam.getId())));
	}

	@Test
	void completingAMeetingAndChangingItsLinkEndsTheRecordingInTheRoomItWasIn() {
		Instant at = Instant.now().minus(30, ChronoUnit.MINUTES);
		Meeting meeting = recordedNow(acceptedRequest(), at);

		saving(meeting);

		meetingService.update(meeting.getId(), admin(), completedWithLink("https://meet.google.com/zzz-zzzz-zzz"));

		verify(eventPublisher).publishEvent(new RecordingCompletedEvent("google_meet", "abc-defg-hij", at,
				List.of(meeting.getId())));
	}

	@Test
	void completingAMeetingWithNothingBeingRecordedAsksNoBotToLeave() {
		Instant at = Instant.now().minus(30, ChronoUnit.MINUTES);
		Meeting botNeverSent = recordedNow(acceptedRequest(), at);
		botNeverSent.setBotDispatchedAt(null);
		Meeting notRecorded = recordedNow(acceptedRequest(), at);
		notRecorded.setTranscribeRequested(false);
		Meeting alreadyFinished = recordedNow(acceptedRequest(), at);
		alreadyFinished.setStatus(MeetingStatus.COMPLETED);

		for (Meeting meeting : List.of(botNeverSent, notRecorded, alreadyFinished)) {
			saving(meeting);
			meetingService.update(meeting.getId(), admin(), completedWithLink(null));
			assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		}

		verifyNoInteractions(eventPublisher);
	}

	private LogMeetingRequest logRequest(UUID callerMentorId) {
		return new LogMeetingRequest(
				callerMentorId, Instant.now().minus(1, ChronoUnit.DAYS), 45, "Gündem", "Notlar", "Sonuçlar",
				MeetingStatus.COMPLETED, null, null);
	}

	@Test
	void logMeetingRejectsNonAcceptedRequest() {
		MentorshipRequest request = acceptedRequest();
		request.setStatus(MentorshipRequestStatus.PENDING);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, logRequest(mentorId)))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void logMeetingRejectsWrongMentor() {
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, logRequest(otherMentorId)))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void logMeetingRejectsUnknownRequest() {
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, logRequest(mentorId)))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void logMeetingSavesEntryLinkedToTheRequest() {
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.empty());
		when(meetingRepository.saveAndFlush(any())).thenAnswer(invocation -> {
			Meeting meeting = invocation.getArgument(0);
			meeting.setId(UUID.randomUUID());
			return meeting;
		});

		MeetingResponse response = meetingService.logMeeting(requestId, logRequest(mentorId));

		assertThat(response.mentorshipRequestId()).isEqualTo(requestId);
		assertThat(response.mentorId()).isEqualTo(mentorId);
		assertThat(response.status()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(response.notes()).isEqualTo("Notlar");
		assertThat(response.transcribeRequested()).isFalse();
	}

	@Test
	void logMeetingPersistsTranscriptRequestAndMeetLink() {
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.empty());
		when(meetingRepository.saveAndFlush(any())).thenAnswer(invocation -> {
			Meeting meeting = invocation.getArgument(0);
			meeting.setId(UUID.randomUUID());
			return meeting;
		});

		MeetingResponse response = meetingService.logMeeting(
				requestId,
				new LogMeetingRequest(
						mentorId,
						Instant.parse("2026-09-10T10:00:00Z"),
						45,
						null,
						null,
						null,
						MeetingStatus.SCHEDULED,
						"https://meet.google.com/abc-defg-hij",
						true));

		assertThat(response.transcribeRequested()).isTrue();
		assertThat(response.meetLink()).isEqualTo("https://meet.google.com/abc-defg-hij");
		assertThat(response.status()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void logMeetingUpdatesExistingRequestMeetingInsteadOfDuplicating() {
		MentorshipRequest request = acceptedRequest();
		Meeting existing = Meeting.forLoggedEntry(
				request,
				Instant.parse("2026-09-10T10:00:00Z"),
				45,
				"Eski",
				null,
				null,
				MeetingStatus.SCHEDULED,
				null,
				false);
		existing.setId(UUID.fromString("00000000-0000-0000-0000-000000000501"));
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.of(existing));
		when(meetingRepository.saveAndFlush(existing)).thenReturn(existing);

		MeetingResponse response = meetingService.logMeeting(
				requestId,
				new LogMeetingRequest(
						mentorId,
						Instant.parse("2026-09-10T11:00:00Z"),
						45,
						null,
						null,
						null,
						MeetingStatus.SCHEDULED,
						"https://meet.google.com/abc-defg-hij",
						true));

		assertThat(response.id()).isEqualTo(existing.getId());
		assertThat(response.meetLink()).isEqualTo("https://meet.google.com/abc-defg-hij");
		assertThat(response.transcribeRequested()).isTrue();
		assertThat(response.scheduledAt()).isEqualTo(Instant.parse("2026-09-10T11:00:00Z"));
	}

	@Test
	void findTimelineForRequestListsMeetingsByMentorAndOrganization() {
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));
		Meeting meeting = Meeting.forLoggedEntry(
				acceptedRequest(), Instant.now(), 30, null, null, null, MeetingStatus.COMPLETED, null, false);
		meeting.setId(UUID.randomUUID());
		when(meetingRepository.findByMentorIdAndOrganizationIdOrderByScheduledAtDesc(mentorId, organizationId))
				.thenReturn(List.of(meeting));

		List<MeetingResponse> timeline = meetingService.findTimelineForRequest(requestId, mentorId);

		assertThat(timeline).hasSize(1);
	}

	@Test
	void updateAppliesOnlyProvidedFields() {
		Meeting meeting = Meeting.forLoggedEntry(
				acceptedRequest(), Instant.now(), 30, "Gündem", "Eski not", null, MeetingStatus.SCHEDULED, null,
				false);
		UUID meetingId = UUID.randomUUID();
		meeting.setId(meetingId);
		when(meetingRepository.findById(meetingId)).thenReturn(Optional.of(meeting));
		when(meetingRepository.saveAll(any())).thenReturn(List.of(meeting));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meetingId, admin(),
				new UpdateMeetingRequest("Yeni not", null, MeetingStatus.COMPLETED, null, null, null));

		assertThat(response.notes()).isEqualTo("Yeni not");
		assertThat(response.status()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(response.agenda()).isEqualTo("Gündem");
	}

	@Test
	void updateAppliesTranscriptRequestAndMeetLink() {
		Meeting meeting = Meeting.forLoggedEntry(
				acceptedRequest(), Instant.now(), 30, "Gündem", null, null, MeetingStatus.SCHEDULED, null,
				false);
		UUID meetingId = UUID.randomUUID();
		meeting.setId(meetingId);
		when(meetingRepository.findById(meetingId)).thenReturn(Optional.of(meeting));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meetingId, admin(),
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/abc-defg-hij", true));

		assertThat(response.meetLink()).isEqualTo("https://meet.google.com/abc-defg-hij");
		assertThat(response.transcribeRequested()).isTrue();
	}

	@Test
	void updateRejectsUnknownMeeting() {
		UUID meetingId = UUID.randomUUID();
		when(meetingRepository.findById(meetingId)).thenReturn(Optional.empty());

		assertThatThrownBy(
				() -> meetingService.update(meetingId, UUID.randomUUID(),
						new UpdateMeetingRequest("Not", null, null, null, null, null)))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void findAllWithOrganizationIdReturnsOnlyThatOrganizationsMeetings() {
		UUID demoOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID demoMentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		Meeting meeting = namedMeeting(
				UUID.fromString("00000000-0000-0000-0000-000000000302"), demoOrganizationId, demoMentorId,
				"MVP check-in", MeetingStatus.SCHEDULED, 90);

		when(meetingRepository.findByOrganizationIdOrderByScheduledAtDesc(demoOrganizationId))
				.thenReturn(List.of(meeting));

		UUID admin = admin();
		when(startupAccessService.isTeamOrStaff(any(), eq(demoOrganizationId))).thenReturn(true);

		List<MeetingResponse> result = meetingService.findAll(admin, demoOrganizationId, null);

		assertThat(result).hasSize(1);
		assertThat(result.get(0).organizationId()).isEqualTo(demoOrganizationId);
		assertThat(result.get(0).mentorId()).isEqualTo(demoMentorId);
	}

	@Test
	void findAllWithMentorIdReturnsThatMentorsMeetingsAcrossOrganizations() {
		UUID otherOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000102");
		UUID demoMentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		Meeting meeting = namedMeeting(
				UUID.fromString("00000000-0000-0000-0000-000000000303"), otherOrganizationId, demoMentorId,
				"GreenLoop check-in", MeetingStatus.SCHEDULED, 60);

		when(meetingRepository.findByMentorIdOrderByScheduledAtDesc(demoMentorId))
				.thenReturn(List.of(meeting));

		List<MeetingResponse> result = meetingService.findAll(admin(), null, demoMentorId);

		assertThat(result).hasSize(1);
		assertThat(result.get(0).mentorId()).isEqualTo(demoMentorId);
		assertThat(result.get(0).organizationId()).isEqualTo(otherOrganizationId);
	}

	@Test
	void findAllPrefersMentorIdOverOrganizationIdWhenBothProvided() {
		UUID demoOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID demoMentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		Meeting meeting = namedMeeting(
				UUID.fromString("00000000-0000-0000-0000-000000000304"), demoOrganizationId, demoMentorId,
				"Mentor-scoped view", MeetingStatus.SCHEDULED, 60);

		when(meetingRepository.findByMentorIdOrderByScheduledAtDesc(demoMentorId))
				.thenReturn(List.of(meeting));

		List<MeetingResponse> result = meetingService.findAll(admin(), demoOrganizationId, demoMentorId);

		assertThat(result).hasSize(1);
		verify(meetingRepository, never()).findByOrganizationIdOrderByScheduledAtDesc(any());
	}

	@Test
	void createSetsMentorWhenProvidedAndMentorRoleIsValid() {
		UUID demoOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID demoMentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000301");

		Organization organization = namedOrganization(demoOrganizationId, "Teknokent");
		AppUser mentor = namedUser(demoMentorId, "Dr. Kemal Arslan", UserRole.MENTOR);
		CreateMeetingRequest request = new CreateMeetingRequest(
				demoOrganizationId,
				demoMentorId,
				Instant.parse("2026-09-15T16:00:00Z"),
				45,
				"Growth roadmap session",
				"Discuss next milestone",
				"Share final plan after review",
				"https://meet.google.com/demo-link",
				MeetingStatus.SCHEDULED,
				null,
				null);

		when(domainLookupService.requireUser(demoMentorId)).thenReturn(mentor);
		when(domainLookupService.requireOrganization(demoOrganizationId)).thenReturn(organization);
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				demoMentorId, demoOrganizationId, MentorshipRequestStatus.ACCEPTED))
				.thenReturn(Optional.empty());
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				demoMentorId, demoOrganizationId, MentorshipRequestStatus.PENDING))
				.thenReturn(Optional.empty());
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				demoMentorId, demoOrganizationId, MentorshipRequestStatus.MORE_INFO_REQUESTED))
				.thenReturn(Optional.empty());
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				demoMentorId, demoOrganizationId, MentorshipRequestStatus.COUNTER_PROPOSED))
				.thenReturn(Optional.empty());
		AppUser mentee = namedUser(UUID.fromString("00000000-0000-0000-0000-000000000102"), "Ayşe", UserRole.MENTEE);
		when(domainLookupService.requireOrganizationMentee(demoOrganizationId)).thenReturn(mentee);
		when(mentorshipRequestRepository.saveAndFlush(any(MentorshipRequest.class))).thenAnswer(invocation -> {
			MentorshipRequest saved = invocation.getArgument(0);
			saved.setId(UUID.fromString("00000000-0000-0000-0000-000000000401"));
			return saved;
		});
		when(meetingRepository.save(any(Meeting.class))).thenAnswer(invocation -> {
			Meeting saved = invocation.getArgument(0);
			saved.setId(meetingId);
			return saved;
		});
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(demoOrganizationId))
				.thenReturn(List.of(mentee));

		MeetingResponse result = meetingService.createSettled(request);

		assertThat(result.id()).isEqualTo(meetingId);
		assertThat(result.organizationId()).isEqualTo(demoOrganizationId);
		assertThat(result.mentorId()).isEqualTo(demoMentorId);
		assertThat(result.status()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(result.transcribeRequested()).isFalse();
		assertThat(result.mentorshipRequestId())
				.isEqualTo(UUID.fromString("00000000-0000-0000-0000-000000000401"));
		verify(notificationService).createAndMail(
				eq(mentee),
				eq(NotificationCategory.MEETING_CHANGE),
				eq("Yeni görüşme planlandı"),
				org.mockito.ArgumentMatchers
						.contains("Teknokent için yeni bir görüşme planladı · 15 Eylül Salı · 19:00."),
				eq("/mentorships?tab=active"));
	}

	@Test
	void createPersistsTranscriptRequest() {
		UUID demoOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID demoMentorId = UUID.fromString("00000000-0000-0000-0000-000000000201");
		UUID meetingId = UUID.fromString("00000000-0000-0000-0000-000000000302");

		Organization organization = namedOrganization(demoOrganizationId, "Teknokent");
		AppUser mentor = namedUser(demoMentorId, "Dr. Kemal Arslan", UserRole.MENTOR);
		CreateMeetingRequest request = new CreateMeetingRequest(
				demoOrganizationId,
				demoMentorId,
				Instant.parse("2026-09-15T16:00:00Z"),
				45,
				"Growth roadmap session",
				null,
				null,
				"https://meet.google.com/demo-link",
				MeetingStatus.SCHEDULED,
				true,
				null);

		when(domainLookupService.requireUser(demoMentorId)).thenReturn(mentor);
		when(domainLookupService.requireOrganization(demoOrganizationId)).thenReturn(organization);
		MentorshipRequest accepted = new MentorshipRequest();
		accepted.setId(UUID.fromString("00000000-0000-0000-0000-000000000401"));
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				demoMentorId, demoOrganizationId, MentorshipRequestStatus.ACCEPTED))
				.thenReturn(Optional.of(accepted));
		when(meetingRepository.findLiveByMentorshipRequestId(accepted.getId())).thenReturn(Optional.empty());
		when(meetingRepository.save(any(Meeting.class))).thenAnswer(invocation -> {
			Meeting saved = invocation.getArgument(0);
			saved.setId(meetingId);
			return saved;
		});

		MeetingResponse result = meetingService.createSettled(request);

		assertThat(result.transcribeRequested()).isTrue();
		assertThat(result.mentorshipRequestId()).isEqualTo(accepted.getId());
	}

	@Test
	void createThrowsWhenMentorIsNotMentorRole() {
		UUID demoOrganizationId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000202");

		AppUser nonMentor = namedUser(userId, "Elif Demir", UserRole.MENTEE);
		CreateMeetingRequest request = new CreateMeetingRequest(
				demoOrganizationId,
				userId,
				Instant.parse("2026-09-15T16:00:00Z"),
				45,
				"Growth roadmap session",
				null,
				null,
				null,
				MeetingStatus.SCHEDULED,
				null,
				null);

		when(domainLookupService.requireUser(userId)).thenReturn(nonMentor);

		assertThatThrownBy(() -> meetingService.createSettled(request))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("MENTOR role");
	}

	@Test
	void inviteGuestCopiesTheMeetingOntoAnotherStartup() {
		UUID sourceId = UUID.randomUUID();
		UUID guestOrgId = UUID.randomUUID();
		Instant at = Instant.parse("2026-09-15T16:00:00Z");
		Meeting source = namedMeeting(sourceId, organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		source.setMeetLink("https://meet.google.com/abc-defg-hij");
		source.setScheduledAt(at);
		Organization guestOrg = namedOrganization(guestOrgId, "NovaMed");

		when(meetingRepository.findById(sourceId)).thenReturn(Optional.of(source));
		when(domainLookupService.requireOrganization(guestOrgId)).thenReturn(guestOrg);
		when(meetingRepository.findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(mentorId, guestOrgId, at,
				MeetingStatus.CANCELLED))
				.thenReturn(Optional.empty());
		when(meetingRepository.save(any(Meeting.class))).thenAnswer(invocation -> {
			Meeting saved = invocation.getArgument(0);
			saved.setId(UUID.randomUUID());
			return saved;
		});

		MeetingResponse result = meetingService.inviteGuest(sourceId, admin(),
				new InviteMeetingGuestRequest(guestOrgId, null));

		assertThat(result.organizationId()).isEqualTo(guestOrgId);
		assertThat(result.meetLink()).isEqualTo("https://meet.google.com/abc-defg-hij");
		assertThat(result.mentorId()).isEqualTo(mentorId);
	}

	@Test
	void inviteGuestReturnsTheExistingCopyInsteadOfDuplicating() {
		UUID sourceId = UUID.randomUUID();
		Meeting source = namedMeeting(sourceId, organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		Meeting existing = namedMeeting(UUID.randomUUID(), organizationId, otherMentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);

		when(meetingRepository.findById(sourceId)).thenReturn(Optional.of(source));
		when(domainLookupService.requireUser(otherMentorId))
				.thenReturn(namedUser(otherMentorId, "Ayşe Kaya", UserRole.MENTOR));
		when(meetingRepository.findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(
				otherMentorId, organizationId, source.getScheduledAt(), MeetingStatus.CANCELLED))
				.thenReturn(Optional.of(existing));

		MeetingResponse result = meetingService.inviteGuest(sourceId, admin(),
				new InviteMeetingGuestRequest(null, otherMentorId));

		assertThat(result.id()).isEqualTo(existing.getId());
		verify(meetingRepository, never()).save(any(Meeting.class));
	}

	@Test
	void deleteRoomRemovesEveryCopyWithTheSameMeetLink() {
		Meeting first = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED,
				60);
		first.setMeetLink("https://meet.google.com/abc-defg-hij");
		Meeting second = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), otherMentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		second.setMeetLink("https://meet.google.com/abc-defg-hij");
		second.setScheduledAt(first.getScheduledAt());

		when(meetingRepository.findById(first.getId())).thenReturn(Optional.of(first));
		when(meetingRepository.findByMeetLinkAndScheduledAt(first.getMeetLink(), first.getScheduledAt()))
				.thenReturn(List.of(first, second));

		meetingService.deleteRoom(first.getId(), admin());

		verify(meetingRepository).deleteAll(List.of(first, second));
	}

	@Test
	void deleteRoomByTheMentorCancelsOnlyThisSessionAndKeepsItOnRecord() {
		Meeting thisSession = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		thisSession.setScheduledAt(upcoming());
		thisSession.setMeetLink("https://meet.google.com/abc-defg-hij");
		Meeting nextWeek = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		nextWeek.setMeetLink("https://meet.google.com/abc-defg-hij");
		nextWeek.setScheduledAt(thisSession.getScheduledAt().plus(7, ChronoUnit.DAYS));
		when(meetingRepository.findById(thisSession.getId())).thenReturn(Optional.of(thisSession));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij"))
				.thenReturn(List.of(thisSession, nextWeek));
		when(meetingRepository.findByMeetLinkAndScheduledAt(thisSession.getMeetLink(), thisSession.getScheduledAt()))
				.thenReturn(List.of(thisSession));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));

		cancelsForReal(thisSession, nextWeek);

		meetingService.deleteRoom(thisSession.getId(), mentorId);

		verify(meetingRepository).cancelIfUpcoming(eq(thisSession.getId()), any(), eq(MeetingCancelCategory.OTHER),
				isNull(), any(), any());
		verify(meetingRepository, never()).cancelIfUpcoming(eq(nextWeek.getId()), any(), any(), any(), any(), any());
		verify(meetingRepository, never()).deleteAll(any());
	}

	@Test
	void deleteRoomRefusesSomeoneOutsideTheMeeting() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		meeting.setScheduledAt(upcoming());
		UUID strangerId = UUID.randomUUID();
		AppUser stranger = namedUser(strangerId, "Başka Ekip", UserRole.MENTEE);
		stranger.setOrganization(namedOrganization(UUID.randomUUID(), "Başka"));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(strangerId)).thenReturn(stranger);

		assertForbidden(() -> meetingService.deleteRoom(meeting.getId(), strangerId));
		verify(meetingRepository, never()).deleteAll(any());
		verify(meetingRepository, never()).cancelIfUpcoming(any(), any(), any(), any(), any(), any());
	}

	@Test
	void deleteRoomLetsAnAdminRemoveTheMeeting() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		UUID adminId = UUID.randomUUID();
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(adminId)).thenReturn(namedUser(adminId, "Yönetici", UserRole.ADMIN));

		meetingService.deleteRoom(meeting.getId(), adminId);

		verify(meetingRepository).deleteAll(List.of(meeting));
	}

	@Test
	void findRoomAndInviteGuestRefuseSomeoneWhoIsNotTheMentor() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(otherMentorId)).thenReturn(mentor(otherMentorId));

		assertThatThrownBy(() -> meetingService.findRoom(meeting.getId(), otherMentorId))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> meetingService.inviteGuest(meeting.getId(), otherMentorId,
				new InviteMeetingGuestRequest(UUID.randomUUID(), null)))
				.isInstanceOf(ResponseStatusException.class);
		verify(meetingRepository, never()).save(any(Meeting.class));
	}

	@Test
	void updateRefusesATeamMemberWhoChangesTheLinkTheStatusOrTheRecording() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		UUID menteeId = UUID.randomUUID();
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(menteeId)).thenReturn(teamMember(menteeId));

		for (UpdateMeetingRequest change : List.of(
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/zzz-zzzz-zzz", null),
				new UpdateMeetingRequest(null, null, MeetingStatus.CANCELLED, null, null, null),
				new UpdateMeetingRequest(null, null, null, null, null, true))) {
			assertThatThrownBy(() -> meetingService.update(meeting.getId(), menteeId, change))
					.isInstanceOfSatisfying(ResponseStatusException.class,
							error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		}
		assertThat(meeting.getMeetLink()).isNull();
		assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
	}

	@Test
	void updateRefusesSomeoneOutsideTheMeeting() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		UUID outsiderId = UUID.randomUUID();
		AppUser outsider = namedUser(outsiderId, "Başka Ekip", UserRole.MENTEE);
		outsider.setOrganization(namedOrganization(UUID.randomUUID(), "Başka"));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(outsiderId)).thenReturn(outsider);

		assertThatThrownBy(() -> meetingService.update(meeting.getId(), outsiderId,
				new UpdateMeetingRequest("Not", null, null, null, null, null)))
				.isInstanceOf(ResponseStatusException.class);
	}

	@Test
	void updateLetsATeamMemberWriteNotesAndCloseTheMeetingFromTheAssistant() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		UUID menteeId = UUID.randomUUID();
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(menteeId)).thenReturn(teamMember(menteeId));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meeting.getId(), menteeId,
				new UpdateMeetingRequest("Notlar", "Sonuç", MeetingStatus.COMPLETED, true, null, null));

		assertThat(response.notes()).isEqualTo("Notlar");
		assertThat(response.status()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(response.botDispatchedAt()).isNotNull();
	}

	@Test
	void updateLetsTheMentorChangeTheLink() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meeting.getId(), mentorId,
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/abc-defg-hij", null));

		assertThat(response.meetLink()).isEqualTo("https://meet.google.com/abc-defg-hij");
	}

	@Test
	void updateClosesOnlyTheCopiesOfThisSessionNotOtherMeetingsInTheSameRoom() {
		Meeting thisSession = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		thisSession.setMeetLink("https://meet.google.com/abc-defg-hij");
		Meeting guestCopy = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		guestCopy.setMeetLink("https://meet.google.com/abc-defg-hij?authuser=1");
		Meeting nextWeek = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		nextWeek.setMeetLink("https://meet.google.com/abc-defg-hij");
		nextWeek.setScheduledAt(thisSession.getScheduledAt().plus(7, ChronoUnit.DAYS));
		when(meetingRepository.findById(thisSession.getId())).thenReturn(Optional.of(thisSession));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij"))
				.thenReturn(List.of(thisSession, guestCopy, nextWeek));
		when(meetingRepository.saveAndFlush(thisSession)).thenReturn(thisSession);

		meetingService.update(thisSession.getId(), admin(),
				new UpdateMeetingRequest(null, null, MeetingStatus.COMPLETED, true, null, null));

		assertThat(guestCopy.getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(guestCopy.getBotDispatchedAt()).isNotNull();
		assertThat(nextWeek.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(nextWeek.getBotDispatchedAt()).isNull();
	}

	@Test
	void updateRefusesToCompleteAMeetingThatHasNotStartedForTheMentorAndTheTeam() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(Instant.now().plus(2, ChronoUnit.DAYS));
		meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
		UUID menteeId = UUID.randomUUID();
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(domainLookupService.requireUser(menteeId)).thenReturn(teamMember(menteeId));

		for (UUID actorId : List.of(mentorId, menteeId)) {
			assertThatThrownBy(() -> meetingService.update(meeting.getId(), actorId,
					new UpdateMeetingRequest("Notlar", null, MeetingStatus.COMPLETED, true, null, null)))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessage("Görüşme ancak başlama saatinden sonra tamamlandı olarak işaretlenebilir.");
		}

		assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(meeting.getBotDispatchedAt()).isNull();
		assertThat(meeting.getNotes()).isNull();
		verify(meetingRepository, never()).findByMeetLinkAndScheduledAt(any(), any());
		verify(meetingRepository, never()).saveAll(any());
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
	}

	@Test
	void updateLetsTheMentorWriteNotesButSendsACancelToTheCancelAction() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(Instant.now().plus(2, ChronoUnit.DAYS));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meeting.getId(), mentorId,
				new UpdateMeetingRequest("Hazırlık", null, null, null, null, null));
		assertThat(response.notes()).isEqualTo("Hazırlık");

		assertThatThrownBy(() -> meetingService.update(meeting.getId(), mentorId,
				new UpdateMeetingRequest(null, null, MeetingStatus.CANCELLED, null, null, null)))
				.isInstanceOf(InvalidRequestException.class);
		assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void aCancelledMeetingIsNotReopenedThroughUpdate() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.CANCELLED, 45);
		meeting.setScheduledAt(Instant.now().minus(2, ChronoUnit.HOURS));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));

		assertThatThrownBy(() -> meetingService.update(meeting.getId(), mentorId,
				new UpdateMeetingRequest(null, null, MeetingStatus.COMPLETED, null, null, null)))
				.isInstanceOf(ConflictException.class);
		assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
	}

	private AppUser teamMember(UUID id) {
		AppUser member = namedUser(id, "Ece Öğrenci", UserRole.MENTEE);
		member.setOrganization(namedOrganization(organizationId, "Teknokent"));
		return member;
	}

	private static Meeting namedMeeting(
			UUID id, UUID organizationId, UUID mentorId, String agenda, MeetingStatus status, int durationMinutes) {
		Meeting meeting = new Meeting();
		meeting.setId(id);
		meeting.setOrganization(namedOrganization(organizationId, "Teknokent"));
		meeting.setMentor(namedUser(mentorId, "Dr. Kemal Arslan", UserRole.MENTOR));
		meeting.setScheduledAt(Instant.parse("2026-09-15T16:00:00Z"));
		meeting.setDurationMinutes(durationMinutes);
		meeting.setAgenda(agenda);
		meeting.setStatus(status);
		return meeting;
	}

	private static Organization namedOrganization(UUID id, String name) {
		Organization organization = new Organization();
		organization.setId(id);
		organization.setName(name);
		return organization;
	}

	private static AppUser namedUser(UUID id, String fullName, UserRole role) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setFullName(fullName);
		user.setRole(role);
		return user;
	}

	@Test
	void markBotStoppedCompletesTheRunningSlotAndLeavesLaterOnesAlone() {
		Meeting running = linkedMeeting(Instant.now().minus(15, ChronoUnit.MINUTES), 120);
		Meeting nextWeek = linkedMeeting(Instant.now().plus(7, ChronoUnit.DAYS), 120);
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(
				MeetingStatus.SCHEDULED, "abc-defg-hij")).thenReturn(List.of(running, nextWeek));

		assertThat(meetingService.markBotStopped("abc-defg-hij")).containsExactly(running.getId());

		assertThat(running.getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(running.getBotDispatchedAt()).isNotNull();
		assertThat(nextWeek.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(nextWeek.getBotDispatchedAt()).isNull();
		verify(meetingRepository).saveAll(List.of(running));
	}

	@Test
	void markBotStoppedIgnoresSlotsTheDispatcherHasAlreadyGivenUpOn() {
		Meeting longGone = linkedMeeting(Instant.now().minus(5, ChronoUnit.HOURS), 60);
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(
				MeetingStatus.SCHEDULED, "abc-defg-hij")).thenReturn(List.of(longGone));

		assertThat(meetingService.markBotStopped("abc-defg-hij")).isEmpty();
		assertThat(longGone.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void markBotStoppedClosesAnEndedSlotThatHadABot() {
		Meeting recorded = linkedMeeting(Instant.now().minus(5, ChronoUnit.HOURS), 60);
		recorded.setBotDispatchedAt(Instant.now().minus(5, ChronoUnit.HOURS));
		Meeting nextWeek = linkedMeeting(Instant.now().plus(7, ChronoUnit.DAYS), 60);
		nextWeek.setBotDispatchedAt(Instant.now());
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(
				MeetingStatus.SCHEDULED, "abc-defg-hij")).thenReturn(List.of(recorded, nextWeek));

		assertThat(meetingService.markBotStopped("abc-defg-hij")).containsExactly(recorded.getId());
		assertThat(recorded.getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(nextWeek.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	// The bot joins up to five minutes early; leaving then is not the meeting ending.
	@Test
	void markBotStoppedLeavesAMeetingWhoseBotLeftBeforeTheStart() {
		Meeting startsSoon = linkedMeeting(Instant.now().plus(3, ChronoUnit.MINUTES), 45);
		startsSoon.setBotDispatchedAt(Instant.now().minus(1, ChronoUnit.MINUTES));
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(
				MeetingStatus.SCHEDULED, "abc-defg-hij")).thenReturn(List.of(startsSoon));

		assertThat(meetingService.markBotStopped("abc-defg-hij")).isEmpty();
		assertThat(startsSoon.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void markBotStoppedIgnoresABlankMeetingId() {
		assertThat(meetingService.markBotStopped(" ")).isEmpty();
		verify(meetingRepository, never()).findByStatusAndMeetLinkContainingIgnoreCase(any(), any());
	}

	private static Meeting linkedMeeting(Instant scheduledAt, int durationMinutes) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
		meeting.setScheduledAt(scheduledAt);
		meeting.setDurationMinutes(durationMinutes);
		meeting.setTranscribeRequested(true);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meeting;
	}

	@Test
	void submitFeedback_storesRatingsAndBenefitsForTheMentor() {
		UUID meetingId = UUID.randomUUID();
		AppUser author = mentor(mentorId);
		Meeting meeting = new Meeting();
		meeting.setId(meetingId);
		meeting.setMentor(author);
		meeting.setScheduledAt(Instant.now().minus(1, ChronoUnit.HOURS));

		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(mentorId)).thenReturn(author);
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, mentorId))
				.thenReturn(Optional.empty());
		when(meetingFeedbackRepository.saveAndFlush(any(MeetingFeedback.class)))
				.thenAnswer(invocation -> {
					MeetingFeedback saved = invocation.getArgument(0);
					saved.setId(UUID.randomUUID());
					return saved;
				});

		var response = meetingService.submitFeedback(meetingId, mentorId,
				new SubmitMeetingFeedbackRequest(List.of(5, 4, 5), List.of("Finansal modeli anlamak")));

		assertThat(response.ratings()).containsExactly(5, 4, 5);
		assertThat(response.benefits()).containsExactly("Finansal modeli anlamak");
		verify(eventPublisher).publishEvent(new AchievementsMayChangeEvent(Set.of(mentorId)));
	}

	@Test
	void submitFeedback_rejectsWhenAuthorAlreadySubmitted() {
		UUID meetingId = UUID.randomUUID();
		AppUser author = mentor(mentorId);
		Meeting meeting = new Meeting();
		meeting.setId(meetingId);
		meeting.setMentor(author);
		meeting.setScheduledAt(Instant.now().minus(1, ChronoUnit.HOURS));

		MeetingFeedback existing = new MeetingFeedback();
		existing.setId(UUID.randomUUID());
		existing.setMeeting(meeting);
		existing.setAuthor(author);
		existing.setCreatedAt(Instant.now());
		existing.getRatings().addAll(List.of(1, 1, 1));

		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(mentorId)).thenReturn(author);
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, mentorId))
				.thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> meetingService.submitFeedback(meetingId, mentorId,
				new SubmitMeetingFeedbackRequest(List.of(5, 5, 5), List.of())))
				.isInstanceOf(ConflictException.class)
				.hasMessageContaining("already submitted");
		verify(meetingFeedbackRepository, never()).saveAndFlush(any(MeetingFeedback.class));
	}

	@Test
	void submitFeedback_rejectsSomebodyWhoWasNotInTheMeeting() {
		UUID meetingId = UUID.randomUUID();
		AppUser outsider = mentor(otherMentorId);
		Meeting meeting = new Meeting();
		meeting.setId(meetingId);
		meeting.setMentor(mentor(mentorId));

		when(domainLookupService.requireMeeting(meetingId)).thenReturn(meeting);
		when(domainLookupService.requireUser(otherMentorId)).thenReturn(outsider);

		assertThatThrownBy(() -> meetingService.submitFeedback(meetingId, otherMentorId,
				new SubmitMeetingFeedbackRequest(List.of(5, 5, 5), List.of())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("participant");
	}

	@Test
	void ratedMeetingIds_returnsOnlyTheMeetingsTheAuthorRatedInOneLookup() {
		UUID authorId = UUID.randomUUID();
		UUID rated = UUID.randomUUID();
		UUID unrated = UUID.randomUUID();
		Meeting meeting = new Meeting();
		meeting.setId(rated);
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		when(meetingFeedbackRepository.findByMeetingIdInAndAuthorId(List.of(rated, unrated), authorId))
				.thenReturn(List.of(feedback));

		assertThat(meetingService.ratedMeetingIds(List.of(rated, unrated), authorId)).containsExactly(rated);
	}

	@Test
	void ratedMeetingIds_skipsTheQueryForNoMeetingsAndRejectsTooMany() {
		UUID authorId = UUID.randomUUID();
		assertThat(meetingService.ratedMeetingIds(List.of(), authorId)).isEmpty();
		List<UUID> tooMany = java.util.stream.Stream.generate(UUID::randomUUID).limit(51).toList();

		assertThatThrownBy(() -> meetingService.ratedMeetingIds(tooMany, authorId))
				.isInstanceOf(InvalidRequestException.class);
		verify(meetingFeedbackRepository, never()).findByMeetingIdInAndAuthorId(any(), any());
	}

	private CreateMeetingRequest createRequest(UUID mentor, String meetLink, Boolean transcribe,
			List<String> documents) {
		return new CreateMeetingRequest(
				organizationId, mentor, Instant.parse("2026-09-15T16:00:00Z"), 45, "Yol haritası", null, null,
				meetLink, MeetingStatus.SCHEDULED, transcribe, documents);
	}

	private void savingMeetingsAsTheyAre() {
		when(meetingRepository.save(any(Meeting.class))).thenAnswer(invocation -> invocation.getArgument(0));
	}

	private MentorshipRequest requestInStatus(MentorshipRequestStatus status) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setStatus(status);
		return request;
	}

	@Test
	void createWithoutAMentorSavesAStandaloneMeetingAndTellsOnlyTheMentees() {
		AppUser mentee = namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE);
		AppUser teammateWhoMentors = namedUser(UUID.randomUUID(), "Bora", UserRole.MENTOR);
		when(domainLookupService.requireOrganization(organizationId))
				.thenReturn(namedOrganization(organizationId, "Teknokent"));
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(organizationId))
				.thenReturn(List.of(mentee, teammateWhoMentors));
		savingMeetingsAsTheyAre();

		MeetingResponse result = meetingService.createSettled(createRequest(null, null, null, List.of("Sunum")));

		assertThat(result.mentorId()).isNull();
		assertThat(result.mentorshipRequestId()).isNull();
		verify(notificationService).createAndMail(
				mentee,
				NotificationCategory.MEETING_CHANGE,
				"Yeni görüşme planlandı",
				"Mentörünüz, Teknokent için yeni bir görüşme planladı · 15 Eylül Salı · 19:00.",
				"/mentorships?tab=active");
		verify(notificationService, never()).createAndMail(eq(teammateWhoMentors), any(), any(), any(), any());
		verify(notificationService, never()).create(eq(teammateWhoMentors), any(), any(), any(), any());
		verifyNoInteractions(mentorshipRequestRepository, documentRequestService);
	}

	@Test
	void createAcceptsAWaitingRequestWhenTheAcceptedOneAlreadyHasItsMeeting() {
		AppUser mentor = namedUser(mentorId, "Dr. Kemal Arslan", UserRole.MENTOR);
		MentorshipRequest alreadyMet = requestInStatus(MentorshipRequestStatus.ACCEPTED);
		MentorshipRequest waiting = requestInStatus(MentorshipRequestStatus.PENDING);
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(domainLookupService.requireOrganization(organizationId))
				.thenReturn(namedOrganization(organizationId, "Teknokent"));
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				mentorId, organizationId, MentorshipRequestStatus.ACCEPTED)).thenReturn(Optional.of(alreadyMet));
		when(meetingRepository.findLiveByMentorshipRequestId(alreadyMet.getId()))
				.thenReturn(Optional.of(new Meeting()));
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				mentorId, organizationId, MentorshipRequestStatus.PENDING)).thenReturn(Optional.of(waiting));
		when(meetingRepository.findLiveByMentorshipRequestId(waiting.getId())).thenReturn(Optional.empty());
		when(mentorshipRequestRepository.saveAndFlush(waiting)).thenReturn(waiting);
		savingMeetingsAsTheyAre();

		MeetingResponse result = meetingService.createSettled(
				createRequest(mentorId, null, null, List.of("Finansal tablo")));

		assertThat(result.mentorshipRequestId()).isEqualTo(waiting.getId());
		assertThat(waiting.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(waiting.getMentorMessage()).isEqualTo("Takvimden oluşturuldu");
		verify(domainLookupService, never()).requireOrganizationMentee(any());
		verify(documentRequestService).saveTitlesOnMeeting(any(Meeting.class), eq(mentor),
				eq(List.of("Finansal tablo")));
	}

	@Test
	void createStartsANewMentorshipWhenEveryExistingRequestAlreadyHasAMeeting() {
		AppUser mentor = namedUser(mentorId, "Dr. Kemal Arslan", UserRole.MENTOR);
		AppUser mentee = namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE);
		MentorshipRequest waiting = requestInStatus(MentorshipRequestStatus.PENDING);
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor);
		when(domainLookupService.requireOrganization(organizationId))
				.thenReturn(namedOrganization(organizationId, "Teknokent"));
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				eq(mentorId), eq(organizationId), any())).thenReturn(Optional.empty());
		when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				mentorId, organizationId, MentorshipRequestStatus.PENDING)).thenReturn(Optional.of(waiting));
		when(meetingRepository.findLiveByMentorshipRequestId(waiting.getId())).thenReturn(Optional.of(new Meeting()));
		when(domainLookupService.requireOrganizationMentee(organizationId)).thenReturn(mentee);
		when(mentorshipRequestRepository.saveAndFlush(any(MentorshipRequest.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));
		savingMeetingsAsTheyAre();

		meetingService.createSettled(createRequest(mentorId, null, null, null));

		assertThat(waiting.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(mentorshipRequestRepository, never()).saveAndFlush(waiting);
		verify(mentorshipRequestRepository).saveAndFlush(org.mockito.ArgumentMatchers.argThat(
				created -> created.getStatus() == MentorshipRequestStatus.ACCEPTED
						&& created.getRequester().equals(mentee)
						&& "Yol haritası".equals(created.getSupportArea())));
	}

	// One bot joins per Meet link, so a second meeting on the link shares it and never needs a free bot.
	@Test
	void createOnALinkThatAlreadyHasItsBotSharesItInsteadOfAskingForAFreeOne() {
		String link = "https://meet.google.com/abc-defg-hij";
		Instant dispatched = Instant.parse("2026-09-15T15:55:00Z");
		Meeting inTheRoom = new Meeting();
		inTheRoom.setBotDispatchedAt(dispatched);
		when(domainLookupService.requireOrganization(organizationId))
				.thenReturn(namedOrganization(organizationId, "Teknokent"));
		when(meetingRepository.findByMeetLinkAndScheduledAt(link, Instant.parse("2026-09-15T16:00:00Z")))
				.thenReturn(List.of(new Meeting(), inTheRoom));
		savingMeetingsAsTheyAre();

		MeetingResponse result = meetingService.createSettled(createRequest(null, link, true, null));

		assertThat(result.botDispatchedAt()).isEqualTo(dispatched);
		verify(meetingRepository, never()).findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(any(), any(),
				any());
	}

	@Test
	void createInAMentorsPersonalRoomStillGetsItsOwnBotWhenAnEarlierMeetingThereHadOne() {
		String link = "https://meet.google.com/abc-defg-hij";
		when(domainLookupService.requireOrganization(organizationId))
				.thenReturn(namedOrganization(organizationId, "Teknokent"));
		when(meetingRepository.findByMeetLinkAndScheduledAt(link, Instant.parse("2026-09-15T16:00:00Z")))
				.thenReturn(List.of());
		when(meetingRepository.findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(any(), any(), any()))
				.thenReturn(List.of());
		savingMeetingsAsTheyAre();

		MeetingResponse result = meetingService.createSettled(createRequest(null, link, true, null));

		assertThat(result.botDispatchedAt()).isNull();
	}

	@Test
	void findRoomLeavesOutOtherSessionsInTheSameMeetRoom() {
		Meeting thisSession = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		thisSession.setMeetLink("https://meet.google.com/abc-defg-hij");
		Meeting otherTeamLastWeek = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), mentorId, "Eski",
				MeetingStatus.COMPLETED, 60);
		otherTeamLastWeek.setMeetLink("https://meet.google.com/abc-defg-hij?authuser=0");
		otherTeamLastWeek.setScheduledAt(thisSession.getScheduledAt().minus(7, ChronoUnit.DAYS));
		when(meetingRepository.findById(thisSession.getId())).thenReturn(Optional.of(thisSession));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij"))
				.thenReturn(List.of(thisSession, otherTeamLastWeek));

		assertThat(meetingService.findRoom(thisSession.getId(), mentorId)).extracting(MeetingResponse::id)
				.containsExactly(thisSession.getId());
	}

	@Test
	void findRoomListsEveryTeamsCopyOfTheSameSession() {
		Meeting first = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED,
				60);
		first.setMeetLink("https://meet.google.com/abc-defg-hij");
		Meeting second = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		second.setMeetLink("https://meet.google.com/abc-defg-hij?authuser=1");
		Meeting otherSite = namedMeeting(UUID.randomUUID(), UUID.randomUUID(), otherMentorId, "Başka",
				MeetingStatus.SCHEDULED, 60);
		otherSite.setMeetLink("https://example.com/abc-defg-hij");
		when(meetingRepository.findById(first.getId())).thenReturn(Optional.of(first));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij"))
				.thenReturn(List.of(first, second, otherSite));

		assertThat(meetingService.findRoom(first.getId(), admin())).extracting(MeetingResponse::id)
				.containsExactly(first.getId(), second.getId());
	}

	@Test
	void findRoomRejectsAnUnknownMeeting() {
		UUID unknown = UUID.randomUUID();
		when(meetingRepository.findById(unknown)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> meetingService.findRoom(unknown, UUID.randomUUID()))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void inviteGuestNeedsAStartupOrAMentorToInvite() {
		assertThatThrownBy(() -> meetingService.inviteGuest(UUID.randomUUID(), UUID.randomUUID(),
				new InviteMeetingGuestRequest(null, null))).isInstanceOf(InvalidRequestException.class);

		verifyNoInteractions(meetingRepository);
	}

	@Test
	void inviteGuestRefusesAGuestMentorWithoutTheMentorRole() {
		UUID sourceId = UUID.randomUUID();
		UUID menteeId = UUID.randomUUID();
		Meeting source = namedMeeting(sourceId, organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		when(meetingRepository.findById(sourceId)).thenReturn(Optional.of(source));
		when(domainLookupService.requireUser(menteeId)).thenReturn(namedUser(menteeId, "Elif Demir", UserRole.MENTEE));

		assertThatThrownBy(
				() -> meetingService.inviteGuest(sourceId, admin(), new InviteMeetingGuestRequest(null, menteeId)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("MENTOR role");
		verify(meetingRepository, never()).save(any(Meeting.class));
	}

	@Test
	void inviteGuestOnAMeetingWithoutAMentorCopiesItForTheOtherStartup() {
		UUID sourceId = UUID.randomUUID();
		UUID guestOrgId = UUID.randomUUID();
		Meeting source = namedMeeting(sourceId, organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		source.setMentor(null);
		when(meetingRepository.findById(sourceId)).thenReturn(Optional.of(source));
		when(domainLookupService.requireOrganization(guestOrgId)).thenReturn(namedOrganization(guestOrgId, "NovaMed"));
		savingMeetingsAsTheyAre();

		MeetingResponse result = meetingService.inviteGuest(sourceId, admin(),
				new InviteMeetingGuestRequest(guestOrgId, null));

		assertThat(result.organizationId()).isEqualTo(guestOrgId);
		assertThat(result.mentorId()).isNull();
		assertThat(result.scheduledAt()).isEqualTo(source.getScheduledAt());
		verify(meetingRepository, never()).findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(any(), any(),
				any(), any());
	}

	@Test
	void inviteGuestCopyKeepsTheBotAlreadySentToTheRoom() {
		UUID sourceId = UUID.randomUUID();
		UUID guestOrgId = UUID.randomUUID();
		Instant dispatched = Instant.parse("2026-09-15T15:55:00Z");
		Meeting source = namedMeeting(sourceId, organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		source.setMeetLink("https://meet.google.com/abc-defg-hij");
		source.setTranscribeRequested(true);
		source.setBotDispatchedAt(dispatched);
		source.setCreatedBy(mentor(mentorId));
		when(meetingRepository.findById(sourceId)).thenReturn(Optional.of(source));
		when(domainLookupService.requireOrganization(guestOrgId)).thenReturn(namedOrganization(guestOrgId, "NovaMed"));
		savingMeetingsAsTheyAre();

		MeetingResponse result = meetingService.inviteGuest(sourceId, admin(),
				new InviteMeetingGuestRequest(guestOrgId, null));

		assertThat(result.botDispatchedAt()).isEqualTo(dispatched);
		assertThat(result.transcribeRequested()).isTrue();
		verify(meetingRepository, never()).findByMeetLinkAndScheduledAt(any(), any());
	}

	@Test
	void logMeetingChangesOnlyWhatWasSentOnAnExistingMeeting() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		String link = "https://meet.google.com/abc-defg-hij";
		MentorshipRequest request = acceptedRequest();
		Meeting existing = Meeting.forLoggedEntry(
				request, at, 45, "Eski gündem", "Eski not", null, MeetingStatus.SCHEDULED, link, true);
		existing.setId(UUID.randomUUID());
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(meetingRepository.findLiveByMentorshipRequestId(requestId)).thenReturn(Optional.of(existing));
		when(meetingRepository.saveAndFlush(existing)).thenReturn(existing);

		MeetingResponse response = meetingService.logMeeting(requestId,
				new LogMeetingRequest(mentorId, null, null, "  Yeni gündem ", null, "Karar alındı", null, null, null));

		assertThat(response.agenda()).isEqualTo("Yeni gündem");
		assertThat(response.outcomes()).isEqualTo("Karar alındı");
		assertThat(response.notes()).isEqualTo("Eski not");
		assertThat(response.scheduledAt()).isEqualTo(at);
		assertThat(response.durationMinutes()).isEqualTo(45);
		assertThat(response.status()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(response.meetLink()).isEqualTo(link);
		assertThat(response.transcribeRequested()).isTrue();
		verify(documentRequestService).copyFromRequestToMeeting(request, existing);
	}

	@Test
	void updateOverwritesTheOutcomesAndLeavesTheNotes() {
		Meeting meeting = Meeting.forLoggedEntry(
				acceptedRequest(), Instant.now(), 30, "Gündem", "Eski not", "Eski sonuç", MeetingStatus.SCHEDULED, null,
				false);
		meeting.setId(UUID.randomUUID());
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meeting.getId(), admin(),
				new UpdateMeetingRequest(null, "Yeni sonuç", null, null, null, null));

		assertThat(response.outcomes()).isEqualTo("Yeni sonuç");
		assertThat(response.notes()).isEqualTo("Eski not");
		verify(meetingRepository, never()).saveAll(any());
	}

	@Test
	void updateRefusesToStartRecordingWhenEveryBotIsBusy() {
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		Meeting meeting = heldCandidate(mentorId, at, "https://meet.google.com/abc-defg-hij", MeetingStatus.SCHEDULED);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		recordingBotsBusyAt(at);

		assertThatThrownBy(() -> meetingService.update(meeting.getId(), admin(),
				new UpdateMeetingRequest(null, null, null, null, null, true))).isInstanceOf(ConflictException.class);
		verify(meetingRepository, never()).saveAndFlush(any());
	}

	@Test
	void updateDoesNotLookForAFreeBotAgainForAMeetingAlreadyBeingRecorded() {
		Meeting meeting = heldCandidate(mentorId, Instant.parse("2026-09-10T10:00:00Z"),
				"https://meet.google.com/abc-defg-hij", MeetingStatus.SCHEDULED);
		meeting.setTranscribeRequested(true);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meeting.getId(), admin(),
				new UpdateMeetingRequest("Not", null, null, null, null, true));

		assertThat(response.transcribeRequested()).isTrue();
		verify(meetingRepository, never()).findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(any(), any(),
				any());
	}

	@Test
	void updateRecordsTheBotOnEveryMeetingInTheRoomWithoutTouchingTheirStatus() {
		String link = "https://meet.google.com/abc-defg-hij";
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		Instant sentEarlier = at.minus(4, ChronoUnit.MINUTES);
		Meeting meeting = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		Meeting guest = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		Meeting alreadyMarked = heldCandidate(otherMentorId, at, link, MeetingStatus.CANCELLED);
		alreadyMarked.setBotDispatchedAt(sentEarlier);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMeetLinkAndScheduledAt(link, at))
				.thenReturn(List.of(meeting, guest, alreadyMarked));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		MeetingResponse response = meetingService.update(meeting.getId(), admin(),
				new UpdateMeetingRequest(null, null, null, true, null, null));

		assertThat(response.botDispatchedAt()).isNotNull();
		assertThat(guest.getBotDispatchedAt()).isEqualTo(response.botDispatchedAt());
		assertThat(alreadyMarked.getBotDispatchedAt()).isEqualTo(sentEarlier);
		assertThat(guest.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(alreadyMarked.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		verify(meetingRepository).saveAll(List.of(meeting, guest, alreadyMarked));
	}

	@Test
	void completingAMeetingCompletesItsRoommatesAndGivesThemItsBotTime() {
		String link = "https://meet.google.com/abc-defg-hij";
		Instant at = Instant.parse("2026-09-10T10:00:00Z");
		Instant sentEarlier = at.minus(4, ChronoUnit.MINUTES);
		Meeting meeting = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		meeting.setBotDispatchedAt(sentEarlier);
		Meeting guest = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMeetLinkAndScheduledAt(link, at)).thenReturn(List.of(meeting, guest));
		when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);

		meetingService.update(meeting.getId(), admin(),
				new UpdateMeetingRequest(null, null, MeetingStatus.COMPLETED, null, null, null));

		assertThat(guest.getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(guest.getBotDispatchedAt()).isEqualTo(sentEarlier);
		assertThat(meeting.getBotDispatchedAt()).isEqualTo(sentEarlier);
	}

	@Test
	void markBotStoppedIgnoresAMissingMeetingId() {
		assertThat(meetingService.markBotStopped(null)).isEmpty();

		verifyNoInteractions(meetingRepository);
	}

	@Test
	void markBotStoppedLeavesAMeetingOnAnotherSiteWhoseLinkOnlyContainsTheCode() {
		Meeting elsewhere = linkedMeeting(Instant.now().minus(15, ChronoUnit.MINUTES), 120);
		elsewhere.setMeetLink("https://example.com/rooms/abc-defg-hij");
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(
				MeetingStatus.SCHEDULED, "abc-defg-hij")).thenReturn(List.of(elsewhere));

		assertThat(meetingService.markBotStopped(" abc-defg-hij ")).isEmpty();
		assertThat(elsewhere.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	// Without a length a meeting counts as one hour, plus the hour the dispatcher keeps trying after it.
	@Test
	void markBotStoppedTreatsAMeetingWithoutALengthAsOneHourLong() {
		Meeting stillInItsSlot = linkedMeeting(Instant.now().minus(90, ChronoUnit.MINUTES), 60);
		stillInItsSlot.setDurationMinutes(null);
		Meeting longOver = linkedMeeting(Instant.now().minus(150, ChronoUnit.MINUTES), 60);
		longOver.setDurationMinutes(null);
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(
				MeetingStatus.SCHEDULED, "abc-defg-hij")).thenReturn(List.of(stillInItsSlot, longOver));

		assertThat(meetingService.markBotStopped("abc-defg-hij")).containsExactly(stillInItsSlot.getId());
		assertThat(longOver.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	private Meeting feedbackMeeting(AppUser meetingMentor) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(meetingMentor);
		meeting.setOrganization(organization());
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setScheduledAt(Instant.now().minus(1, ChronoUnit.MINUTES));
		return meeting;
	}

	private AppUser menteeOf(Organization team) {
		AppUser mentee = namedUser(UUID.randomUUID(), "Ece Öğrenci", UserRole.MENTEE);
		mentee.setOrganization(team);
		return mentee;
	}

	private void savingFeedbackAsItIs() {
		when(meetingFeedbackRepository.saveAndFlush(any(MeetingFeedback.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));
	}

	@Test
	void feedbackFromATeamMemberAlsoRechecksTheMentorsAchievements() {
		Meeting meeting = feedbackMeeting(mentor(mentorId));
		AppUser mentee = menteeOf(organization());
		when(domainLookupService.requireMeeting(meeting.getId())).thenReturn(meeting);
		when(domainLookupService.requireUser(mentee.getId())).thenReturn(mentee);
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meeting.getId(), mentee.getId()))
				.thenReturn(Optional.empty());
		savingFeedbackAsItIs();

		var response = meetingService.submitFeedback(meeting.getId(), mentee.getId(),
				new SubmitMeetingFeedbackRequest(List.of(4, 5, 3), List.of()));

		assertThat(response.authorId()).isEqualTo(mentee.getId());
		assertThat(response.createdAt()).isNotNull();
		verify(eventPublisher).publishEvent(new AchievementsMayChangeEvent(Set.of(mentee.getId(), mentorId)));
	}

	@Test
	void feedbackOnAMeetingWithoutAMentorRechecksOnlyTheAuthor() {
		Meeting meeting = feedbackMeeting(null);
		AppUser mentee = menteeOf(organization());
		when(domainLookupService.requireMeeting(meeting.getId())).thenReturn(meeting);
		when(domainLookupService.requireUser(mentee.getId())).thenReturn(mentee);
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meeting.getId(), mentee.getId()))
				.thenReturn(Optional.empty());
		savingFeedbackAsItIs();

		meetingService.submitFeedback(meeting.getId(), mentee.getId(),
				new SubmitMeetingFeedbackRequest(List.of(4, 5, 3), List.of()));

		verify(eventPublisher).publishEvent(new AchievementsMayChangeEvent(Set.of(mentee.getId())));
	}

	@Test
	void feedbackFromAMemberOfAnotherStartupIsRefused() {
		Meeting meeting = feedbackMeeting(mentor(mentorId));
		AppUser outsider = menteeOf(namedOrganization(UUID.randomUUID(), "Başka Takım"));
		when(domainLookupService.requireMeeting(meeting.getId())).thenReturn(meeting);
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);

		assertThatThrownBy(() -> meetingService.submitFeedback(meeting.getId(), outsider.getId(),
				new SubmitMeetingFeedbackRequest(List.of(5, 5, 5), List.of())))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("participant");
		verify(meetingFeedbackRepository, never()).saveAndFlush(any(MeetingFeedback.class));
		verifyNoInteractions(eventPublisher);
	}

	@Test
	void nobodyCanRateAMeetingThatHasNotStarted() {
		Meeting meeting = feedbackMeeting(mentor(mentorId));
		meeting.setScheduledAt(Instant.now().plus(10, ChronoUnit.MINUTES));

		assertNeitherSideCanRate(meeting, "Görüşme ancak başlama saatinden sonra değerlendirilebilir.");
	}

	@Test
	void nobodyCanRateACancelledMeetingEvenAfterItsTime() {
		Meeting meeting = feedbackMeeting(mentor(mentorId));
		meeting.setStatus(MeetingStatus.CANCELLED);

		assertNeitherSideCanRate(meeting, "İptal edilen bir görüşme değerlendirilemez.");
	}

	private void assertNeitherSideCanRate(Meeting meeting, String message) {
		AppUser mentee = menteeOf(organization());
		AppUser itsMentor = meeting.getMentor();
		when(domainLookupService.requireMeeting(meeting.getId())).thenReturn(meeting);
		for (AppUser author : List.of(itsMentor, mentee)) {
			when(domainLookupService.requireUser(author.getId())).thenReturn(author);

			assertThatThrownBy(() -> meetingService.submitFeedback(meeting.getId(), author.getId(),
					new SubmitMeetingFeedbackRequest(List.of(5, 5, 5), List.of())))
					.isInstanceOf(InvalidRequestException.class)
					.hasMessage(message);
		}
		verify(meetingFeedbackRepository, never()).saveAndFlush(any(MeetingFeedback.class));
		verifyNoInteractions(eventPublisher);
	}

	@Test
	void findFeedbackReturnsWhatTheAuthorLeftAndNothingForSomebodyWhoLeftNone() {
		Meeting meeting = feedbackMeeting(mentor(mentorId));
		MeetingFeedback left = new MeetingFeedback();
		left.setId(UUID.randomUUID());
		left.setMeeting(meeting);
		left.setAuthor(mentor(mentorId));
		left.getRatings().addAll(List.of(5, 4, 3));
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meeting.getId(), mentorId))
				.thenReturn(Optional.of(left));
		when(meetingFeedbackRepository.findByMeetingIdAndAuthorId(meeting.getId(), otherMentorId))
				.thenReturn(Optional.empty());

		assertThat(meetingService.findFeedback(meeting.getId(), mentorId))
				.hasValueSatisfying(feedback -> assertThat(feedback.ratings()).containsExactly(5, 4, 3));
		assertThat(meetingService.findFeedback(meeting.getId(), otherMentorId)).isEmpty();
	}

	@Test
	void confirmHeldRefusesAMeetingThatHasNoMentor() {
		Meeting meeting = heldCandidate(mentorId, Instant.now().minus(1, ChronoUnit.HOURS), null,
				MeetingStatus.SCHEDULED);
		meeting.setMentor(null);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));

		assertThatThrownBy(() -> meetingService.confirmHeld(meeting.getId(), mentorId, true))
				.isInstanceOf(InvalidRequestException.class);
		verify(meetingRepository, never()).saveAll(any());
	}

	@Test
	void confirmHeldKeepsTheTimeASeatWasFirstConfirmed() {
		Instant at = Instant.now().minus(2, ChronoUnit.HOURS);
		Instant confirmedEarlier = at.plus(1, ChronoUnit.HOURS);
		Meeting meeting = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		Meeting confirmedSeat = heldCandidate(mentorId, at, null, MeetingStatus.SCHEDULED);
		confirmedSeat.setHeldConfirmedAt(confirmedEarlier);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMentorIdAndScheduledAt(mentorId, at)).thenReturn(List.of(meeting, confirmedSeat));

		meetingService.confirmHeld(meeting.getId(), mentorId, true);

		assertThat(confirmedSeat.getHeldConfirmedAt()).isEqualTo(confirmedEarlier);
		assertThat(meeting.getHeldConfirmedAt()).isAfter(confirmedEarlier);
	}

	@Test
	void confirmHeldLeavesSeatsOfAnotherMentorOrWithoutOneInTheSameCallAlone() {
		String link = "https://meet.google.com/abc-defg-hij";
		Instant at = Instant.now().minus(2, ChronoUnit.HOURS);
		Meeting meeting = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		Meeting guestMentorSeat = heldCandidate(otherMentorId, at, link, MeetingStatus.SCHEDULED);
		Meeting seatWithoutMentor = heldCandidate(mentorId, at, link, MeetingStatus.SCHEDULED);
		seatWithoutMentor.setMentor(null);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(meetingRepository.findByMeetLinkAndScheduledAt(link, at))
				.thenReturn(List.of(meeting, guestMentorSeat, seatWithoutMentor));

		meetingService.confirmHeld(meeting.getId(), mentorId, true);

		assertThat(meeting.getHeldConfirmedAt()).isNotNull();
		assertThat(guestMentorSeat.getHeldConfirmedAt()).isNull();
		assertThat(seatWithoutMentor.getHeldConfirmedAt()).isNull();
		verify(meetingRepository).saveAll(List.of(meeting));
	}

	private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
		assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
				error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
	}

	private CreateMeetingRequest plannedBy(UUID mentor, UUID organization, UUID program) {
		return new CreateMeetingRequest(organization, mentor, Instant.parse("2099-09-15T16:00:00Z"), 45, "Gündem",
				null, null, "https://meet.google.com/abc-defg-hij", MeetingStatus.SCHEDULED, null, null, program, null);
	}

	// Reachable from the browser, the scope names whose meetings are listed: only the caller's own, or a startup's
	// for its team and staff.
	@Test
	void findAllRefusesAnotherMentorsCalendarAndAStartupTheCallerIsNotPartOf() {
		AppUser caller = namedUser(mentorId, "Leyla", UserRole.MENTOR);
		when(domainLookupService.requireUser(mentorId)).thenReturn(caller);
		when(startupAccessService.isTeamOrStaff(caller, organizationId)).thenReturn(false);

		assertForbidden(() -> meetingService.findAll(mentorId, null, otherMentorId));
		assertForbidden(() -> meetingService.findAll(mentorId, organizationId, null));

		verifyNoInteractions(meetingRepository);
	}

	@Test
	void findAllListsTheCallersOwnMeetings() {
		when(domainLookupService.requireUser(mentorId)).thenReturn(namedUser(mentorId, "Leyla", UserRole.MENTOR));

		assertThat(meetingService.findAll(mentorId, null, mentorId)).isEmpty();

		verify(meetingRepository).findByMentorIdOrderByScheduledAtDesc(mentorId);
	}

	@Test
	void createRefusesAMeetingInAnotherMentorsNameOrForAnotherTeam() {
		AppUser member = namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE);
		member.setOrganization(namedOrganization(UUID.randomUUID(), "Kendi"));
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);

		assertForbidden(() -> meetingService.create(mentorId, plannedBy(otherMentorId, organizationId, null)));
		assertForbidden(() -> meetingService.create(member.getId(), plannedBy(null, organizationId, null)));

		verify(meetingRepository, never()).save(any(Meeting.class));
		verifyNoInteractions(mentorMeetingTargets);
	}

	// A link opens its room's live transcript and report, and the calendar import saves whatever link an event has.
	@Test
	void aTeamsOwnMeetingLosesItsLinkWhenAnotherTeamsMeetingUsesTheRoom() {
		inTheRoomOfAnImport(namedOrganization(UUID.randomUUID(), "Başka"), MeetingStatus.SCHEDULED);

		meetingService.create(mentorId, new CreateMeetingRequest(null, null, Instant.parse("2099-09-15T16:00:00Z"), 45,
				"Gündem", null, null, "https://meet.google.com/abc-defg-hij", MeetingStatus.SCHEDULED, true, null));

		Meeting saved = savedMeetings(1).getFirst();
		assertThat(saved.getMeetLink()).isNull();
		assertThat(saved.isTranscribeRequested()).as("holds no bot it can never be sent").isFalse();
	}

	@Test
	void aTeamsOwnMeetingKeepsItsLinkInItsOwnRoomOrAfterACancelledMeeting() {
		Organization own = inTheRoomOfAnImport(null, MeetingStatus.SCHEDULED);
		meetingService.create(mentorId, plannedBy(null, null, null));

		inTheRoomOfAnImport(namedOrganization(UUID.randomUUID(), "Başka"), MeetingStatus.CANCELLED);
		meetingService.create(mentorId, plannedBy(null, own.getId(), null));

		assertThat(savedMeetings(2)).extracting(Meeting::getMeetLink)
				.containsOnly("https://meet.google.com/abc-defg-hij");
	}

	/** The caller's team, with one meeting already in the room: another team's, or their own when none is given. */
	private Organization inTheRoomOfAnImport(@Nullable Organization otherTeam, MeetingStatus status) {
		Organization own = namedOrganization(organizationId, "Kendi");
		AppUser member = namedUser(mentorId, "Ayşe", UserRole.MENTEE);
		member.setOrganization(own);
		when(domainLookupService.requireUser(mentorId)).thenReturn(member);
		when(domainLookupService.requireOrganization(organizationId)).thenReturn(own);
		lenient().when(meetingRepository.save(any(Meeting.class))).thenAnswer(call -> call.getArgument(0));
		Meeting there = new Meeting();
		there.setId(UUID.randomUUID());
		there.setOrganization(otherTeam == null ? own : otherTeam);
		there.setStatus(status);
		there.setMeetLink("https://meet.google.com/ABC-defg-hij?authuser=1");
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("abc-defg-hij")).thenReturn(List.of(there));
		return own;
	}

	@Test
	void createRefusesAStartupTheMentorMayNotPlanWith() {
		doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(mentorMeetingTargets)
				.resolve(mentorId, null, null, organizationId);

		assertForbidden(() -> meetingService.create(mentorId, plannedBy(mentorId, organizationId, null)));

		verify(meetingRepository, never()).save(any(Meeting.class));
	}

	// The proxy used to post a program meeting once for each of the program's mentors; that is now done here.
	private Organization programSession(UUID program, AppUser mentee) {
		Organization organization = namedOrganization(organizationId, "Teknokent");
		lenient().when(mentorMeetingTargets.resolve(mentorId, null, program, organizationId))
				.thenReturn(new MentorMeetingTargets.Target(organizationId, Set.of(otherMentorId)));
		lenient().when(domainLookupService.requireUser(mentorId))
				.thenReturn(namedUser(mentorId, "Leyla", UserRole.MENTOR));
		lenient().when(domainLookupService.requireUser(otherMentorId))
				.thenReturn(namedUser(otherMentorId, "Kemal", UserRole.MENTOR));
		lenient().when(domainLookupService.requireOrganization(organizationId)).thenReturn(organization);
		lenient().when(domainLookupService.requireOrganizationMentee(organizationId)).thenReturn(mentee);
		lenient().when(mentorshipRequestRepository.saveAndFlush(any(MentorshipRequest.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));
		lenient().when(meetingRepository.save(any(Meeting.class))).thenAnswer(invocation -> {
			Meeting saved = invocation.getArgument(0);
			saved.setId(UUID.randomUUID());
			return saved;
		});
		lenient().when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(organizationId))
				.thenReturn(List.of(mentee));
		return organization;
	}

	private CreateMeetingBatchRequest batch(UUID program, Set<UUID> copyTo, UUID... organizations) {
		return new CreateMeetingBatchRequest(Instant.parse("2026-12-01T17:00:00Z"), 60, "Gündem", null, false,
				List.of("Sunum"), java.util.Arrays.stream(organizations)
						.map(organization -> new MeetingRecipient(null, program, organization))
						.toList(),
				copyTo);
	}

	private List<Meeting> savedMeetings(int count) {
		ArgumentCaptor<Meeting> saved = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository, times(count)).save(saved.capture());
		return saved.getAllValues();
	}

	@Test
	void aProgramMeetingGoesOnNoOtherMentorsCalendarUnlessTheyAreChosen() {
		UUID program = UUID.randomUUID();
		programSession(program, namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE));

		meetingService.create(mentorId, plannedBy(mentorId, organizationId, program));
		meetingService.createBatch(mentorId, batch(program, null, organizationId));

		assertThat(savedMeetings(2)).extracting(meeting -> meeting.getMentor().getId()).containsOnly(mentorId);
	}

	@Test
	void aChosenMentorGetsACopyThatOpensNoMentorshipAndHearsAboutItOnce() {
		UUID program = UUID.randomUUID();
		UUID secondTeam = UUID.randomUUID();
		AppUser mentee = namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE);
		programSession(program, mentee);
		when(mentorMeetingTargets.resolve(mentorId, null, program, secondTeam))
				.thenReturn(new MentorMeetingTargets.Target(secondTeam, Set.of(otherMentorId)));
		when(domainLookupService.requireOrganization(secondTeam)).thenReturn(namedOrganization(secondTeam, "Vega"));
		when(domainLookupService.requireOrganizationMentee(secondTeam)).thenReturn(mentee);
		MentorshipRequest waiting = requestInStatus(MentorshipRequestStatus.PENDING);
		lenient().when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				eq(otherMentorId), any(), eq(MentorshipRequestStatus.PENDING))).thenReturn(Optional.of(waiting));

		List<MeetingResponse> created = meetingService.createBatch(mentorId,
				batch(program, Set.of(otherMentorId), organizationId, secondTeam));

		assertThat(created).extracting(MeetingResponse::mentorId).containsOnly(mentorId);
		List<Meeting> copies = savedMeetings(4).stream()
				.filter(meeting -> meeting.getMentor().getId().equals(otherMentorId))
				.toList();
		assertThat(copies).hasSize(2).allSatisfy(copy -> assertThat(copy.getMentorshipRequest()).isNull());
		assertThat(savedMeetings(4)).allSatisfy(meeting -> assertThat(meeting.getCreatedBy().getId())
				.isEqualTo(mentorId));
		assertThat(waiting.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		verify(notificationService, times(1)).createAndMail(argThat((AppUser user) -> user != null
				&& otherMentorId.equals(user.getId())), eq(NotificationCategory.MEETING_CHANGE),
				eq("Takvimine bir görüşme eklendi"), argThat((String body) -> body.startsWith(
						"Leyla, takvimine 2 takımla bir görüşme ekledi")),
				eq("/mentor-dashboard/calendar"));
		verify(documentRequestService, times(2)).saveTitlesOnMeeting(any(Meeting.class), any(), any());
		verify(notificationService, times(1)).createAndMail(eq(mentee), any(NotificationCategory.class), any(),
				any(), any());
	}

	@Test
	void aCopyTakesAnAcceptedRequestOfThatMentorThatHasNoMeetingYet() {
		UUID program = UUID.randomUUID();
		programSession(program, namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE));
		MentorshipRequest accepted = requestInStatus(MentorshipRequestStatus.ACCEPTED);
		lenient().when(mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
				otherMentorId, organizationId, MentorshipRequestStatus.ACCEPTED)).thenReturn(Optional.of(accepted));

		meetingService.createBatch(mentorId, batch(program, Set.of(otherMentorId), organizationId));

		assertThat(savedMeetings(2)).filteredOn(meeting -> meeting.getMentor().getId().equals(otherMentorId))
				.extracting(Meeting::getMentorshipRequest).containsExactly(accepted);
	}

	@Test
	void aTeamTheMentorAlreadyMeetsAtThatStartIsNotPlannedTwice() {
		UUID program = UUID.randomUUID();
		programSession(program, namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE));
		Meeting existing = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		Instant at = Instant.parse("2026-12-01T17:00:00Z");
		when(meetingRepository.findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(mentorId,
				organizationId, at, MeetingStatus.CANCELLED)).thenReturn(Optional.of(existing));

		List<MeetingResponse> created = meetingService.createBatch(mentorId,
				batch(program, Set.of(otherMentorId), organizationId, organizationId));

		assertThat(created).extracting(MeetingResponse::id).containsExactly(existing.getId());
		verify(meetingRepository, never()).save(any(Meeting.class));
		verify(notificationService, never()).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void aChosenMentorWhoAlreadyMeetsTheTeamThenGetsNoSecondCopy() {
		UUID program = UUID.randomUUID();
		programSession(program, namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE));
		Instant at = Instant.parse("2026-12-01T17:00:00Z");
		lenient().when(meetingRepository.findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(otherMentorId,
				organizationId, at, MeetingStatus.CANCELLED)).thenReturn(Optional.of(new Meeting()));

		meetingService.createBatch(mentorId, batch(program, Set.of(otherMentorId), organizationId));

		assertThat(savedMeetings(1)).extracting(meeting -> meeting.getMentor().getId()).containsExactly(mentorId);
		verify(notificationService, never()).createAndMail(argThat((AppUser user) -> user != null
				&& otherMentorId.equals(user.getId())), any(), any(), any(), any());
	}

	/** The creator's own row, and the copy of it on another mentor's calendar; neither has a link yet. */
	private List<Meeting> session() {
		Meeting own = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		Meeting copy = namedMeeting(UUID.randomUUID(), organizationId, otherMentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		copy.setScheduledAt(own.getScheduledAt());
		for (Meeting meeting : List.of(own, copy)) {
			meeting.setCreatedBy(mentor(mentorId));
			lenient().when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
			lenient().when(meetingRepository.saveAndFlush(meeting)).thenReturn(meeting);
			lenient().when(domainLookupService.requireUser(meeting.getMentor().getId()))
					.thenReturn(mentor(meeting.getMentor().getId()));
		}
		lenient().when(meetingRepository.findByCreatedByIdAndScheduledAt(mentorId, own.getScheduledAt()))
				.thenReturn(List.of(own, copy));
		return List.of(own, copy);
	}

	@Test
	void theCreatorCancelsEveryCopyOfTheSession() {
		List<Meeting> session = upcomingSession();

		meetingService.deleteRoom(session.getFirst().getId(), mentorId);

		assertThat(session).extracting(Meeting::getStatus).containsOnly(MeetingStatus.CANCELLED);
		verify(meetingRepository, never()).deleteAll(any());
	}

	@Test
	void anAdminRemovesEveryCopyFromAnyOfThem() {
		List<Meeting> session = session();

		meetingService.deleteRoom(session.getLast().getId(), admin());

		verify(meetingRepository).deleteAll(argThat((Iterable<? extends Meeting> removed) -> {
			List<Meeting> list = new ArrayList<>();
			removed.forEach(list::add);
			return list.size() == 2 && list.containsAll(session);
		}));
	}

	@Test
	void aMentorWhoReceivedACopyCancelsOnlyTheirOwn() {
		List<Meeting> session = upcomingSession();

		meetingService.deleteRoom(session.getLast().getId(), otherMentorId);

		assertThat(session).extracting(Meeting::getStatus)
				.containsExactly(MeetingStatus.SCHEDULED, MeetingStatus.CANCELLED);
	}

	@Test
	void aMentorWithACopyCannotRemoveTheCreatorsMeeting() {
		List<Meeting> session = session();

		assertForbidden(() -> meetingService.deleteRoom(session.getFirst().getId(), otherMentorId));

		verify(meetingRepository, never()).deleteAll(any());
	}

	@Test
	void inARoomWithoutAKnownCreatorAMentorCancelsOnlyTheirOwnMeeting() {
		Meeting own = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		Meeting someoneElses = namedMeeting(UUID.randomUUID(), organizationId, otherMentorId, "Gündem",
				MeetingStatus.SCHEDULED, 60);
		for (Meeting meeting : List.of(own, someoneElses)) {
			meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
			meeting.setScheduledAt(upcoming());
		}
		when(meetingRepository.findById(own.getId())).thenReturn(Optional.of(own));
		when(meetingRepository.findByMeetLinkAndScheduledAt(own.getMeetLink(), own.getScheduledAt()))
				.thenReturn(List.of(own, someoneElses));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		cancelsForReal(own, someoneElses);

		meetingService.deleteRoom(own.getId(), mentorId);

		assertThat(own.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(someoneElses.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void theCreatorsNewLinkReachesEveryCopyOfTheSession() {
		List<Meeting> session = session();
		String link = "https://meet.google.com/abc-defg-hij";

		meetingService.update(session.getFirst().getId(), mentorId,
				new UpdateMeetingRequest(null, null, null, null, link, null));

		assertThat(session).extracting(Meeting::getMeetLink).containsOnly(link);
	}

	@Test
	void aNewLinkLeavesACopyThatIsAlreadyOverAlone() {
		List<Meeting> session = session();
		session.getLast().setStatus(MeetingStatus.COMPLETED);

		meetingService.update(session.getFirst().getId(), mentorId,
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/abc-defg-hij", null));

		assertThat(session.getLast().getMeetLink()).isNull();
	}

	@Test
	void aMentorWithACopyCannotSendTheirTeamToAnotherRoom() {
		List<Meeting> session = session();
		Meeting copy = session.getLast();

		assertForbidden(() -> meetingService.update(copy.getId(), otherMentorId,
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/abc-defg-hij", null)));
		assertThat(session).extracting(Meeting::getMeetLink).containsOnlyNulls();
	}

	@Test
	void aMentorWithACopySavesItWithItsLinkUnchanged() {
		Meeting copy = session().getLast();
		copy.setMeetLink("https://meet.google.com/abc-defg-hij");

		MeetingResponse saved = meetingService.update(copy.getId(), otherMentorId,
				new UpdateMeetingRequest("not", null, null, null, "https://meet.google.com/abc-defg-hij", null));

		assertThat(saved.notes()).isEqualTo("not");
	}

	@Test
	void aMentorWhoBringsAGuestIntoTheirMeetingBecomesTheSessionsCreator() {
		Meeting source = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED,
				60);
		when(meetingRepository.findById(source.getId())).thenReturn(Optional.of(source));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(domainLookupService.requireUser(otherMentorId)).thenReturn(mentor(otherMentorId));
		when(meetingRepository.save(any(Meeting.class))).thenAnswer(invocation -> invocation.getArgument(0));

		meetingService.inviteGuest(source.getId(), mentorId, new InviteMeetingGuestRequest(null, otherMentorId));

		ArgumentCaptor<Meeting> copy = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).save(copy.capture());
		assertThat(source.getCreatedBy().getId()).isEqualTo(mentorId);
		assertThat(copy.getValue().getCreatedBy().getId()).isEqualTo(mentorId);
	}

	@Test
	void theRemovalCountIsTheCallersOwnShareOfTheSession() {
		List<Meeting> session = session();

		assertThat(meetingService.removal(session.getFirst().getId(), mentorId))
				.isEqualTo(new MeetingRemovalResponse(2, 1, 2));
		assertThat(meetingService.removal(session.getLast().getId(), otherMentorId))
				.isEqualTo(new MeetingRemovalResponse(1, 1, 1));
		verify(meetingRepository, never()).deleteAll(any());
	}

	@Test
	void cancellingAnUpcomingSessionTellsTheOtherMentorAndTheTeamOnce() {
		List<Meeting> session = upcomingSession();
		AppUser mentee = menteeOf(organization());
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(organizationId)).thenReturn(List.of(mentee));

		meetingService.deleteRoom(session.getFirst().getId(), mentorId);

		verify(notificationService).createAndMail(argThat((AppUser user) -> user != null
				&& otherMentorId.equals(user.getId())), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme iptal edildi"), contains("Neden: Diğer."), eq("/mentor-dashboard/calendar"), any());
		verify(notificationService, times(1)).createAndMail(eq(mentee), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme iptal edildi"), any(), eq("/mentorships?tab=active"), any());
		verify(notificationService, never()).createAndMail(argThat((AppUser user) -> user != null
				&& mentorId.equals(user.getId())), any(), any(), any(), any(), any());
	}

	@Test
	void aMentorTakingTheirCopyOffTellsNoTeamThatStillMeetsTheCreator() {
		List<Meeting> session = upcomingSession();

		meetingService.deleteRoom(session.getLast().getId(), otherMentorId);

		assertThat(session.getLast().getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		verify(notificationService, never()).createAndMail(any(AppUser.class), any(), any(), any(), any(), any());
		verify(appUserRepository, never()).findByOrganizationIdOrderByFullNameAsc(organizationId);
	}

	@Test
	void aSessionThatIsOverIsNotCancelledAndTellsNoOne() {
		List<Meeting> session = session();

		assertThatThrownBy(() -> meetingService.deleteRoom(session.getFirst().getId(), mentorId))
				.isInstanceOf(ConflictException.class);

		assertThat(session).extracting(Meeting::getStatus).containsOnly(MeetingStatus.SCHEDULED);
		verify(meetingRepository, never()).deleteAll(any());
		verify(notificationService, never()).createAndMail(any(AppUser.class), any(), any(), any(), any(), any());
	}

	@Test
	void closingTheSessionClosesEveryCopyButLeavesACancelledOneCancelled() {
		List<Meeting> session = session();
		Meeting cancelledCopy = session.getLast();
		cancelledCopy.setStatus(MeetingStatus.CANCELLED);

		meetingService.update(session.getFirst().getId(), mentorId,
				new UpdateMeetingRequest(null, null, MeetingStatus.COMPLETED, null, null, null));

		assertThat(session.getFirst().getStatus()).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(cancelledCopy.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
	}

	@Test
	void aMentorWithACopyCannotBringPeopleIntoTheSession() {
		Meeting copy = session().getLast();

		assertForbidden(() -> meetingService.inviteGuest(copy.getId(), otherMentorId,
				new InviteMeetingGuestRequest(null, UUID.randomUUID())));
		verify(meetingRepository, never()).save(any(Meeting.class));
	}

	@Test
	void aCopyMovedToAnotherTimeLeavesTheSessionButTheCreatorsOwnStaysTheirs() {
		List<Meeting> session = session();
		Instant later = session.getFirst().getScheduledAt().plus(1, ChronoUnit.DAYS);

		session.getLast().leaveSessionIfMoved(later);
		session.getFirst().leaveSessionIfMoved(later);

		assertThat(session.getLast().getCreatedBy()).isNull();
		assertThat(session.getFirst().getCreatedBy().getId()).isEqualTo(mentorId);
	}

	@Test
	void inviteGuestRefusesAMentorWithoutASharedProgramAndAStartupTheMentorMayNotPlanWith() {
		UUID sourceId = UUID.randomUUID();
		UUID foreignStartup = UUID.randomUUID();
		UUID program = UUID.randomUUID();
		Meeting source = namedMeeting(sourceId, organizationId, mentorId, "Gündem", MeetingStatus.SCHEDULED, 60);
		when(meetingRepository.findById(sourceId)).thenReturn(Optional.of(source));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(mentorMeetingTargets)
				.requireGuestMentor(mentorId, otherMentorId);
		doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(mentorMeetingTargets)
				.resolve(mentorId, null, program, foreignStartup);

		assertForbidden(() -> meetingService.inviteGuest(sourceId, mentorId,
				new InviteMeetingGuestRequest(null, otherMentorId)));
		assertForbidden(() -> meetingService.inviteGuest(sourceId, mentorId,
				new InviteMeetingGuestRequest(foreignStartup, null, program)));

		verify(meetingRepository, never()).save(any(Meeting.class));
	}

	@Test
	void findTimelineForRequestIsOnlyForTheRequestsMentorTeamAndStaff() {
		MentorshipRequest request = acceptedRequest();
		AppUser outsider = namedUser(UUID.randomUUID(), "Yabancı", UserRole.MENTOR);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
		when(domainLookupService.requireUser(outsider.getId())).thenReturn(outsider);
		when(startupAccessService.isTeamOrStaff(outsider, organizationId)).thenReturn(false);

		assertThatThrownBy(() -> meetingService.findTimelineForRequest(requestId, outsider.getId()))
				.isInstanceOf(ResourceNotFoundException.class);

		assertThat(meetingService.findTimelineForRequest(requestId, mentorId)).isEmpty();
	}

	// The browser names no startup for the team's own list; a caller without a team has none.
	@Test
	void findAllWithoutAScopeListsTheSignedInCallersOwnTeam() {
		AppUser member = namedUser(UUID.randomUUID(), "Ayşe", UserRole.MENTEE);
		member.setOrganization(organization());
		AppUser teamless = namedUser(UUID.randomUUID(), "Can", UserRole.MENTEE);
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);
		when(domainLookupService.requireUser(teamless.getId())).thenReturn(teamless);
		when(startupAccessService.isTeamOrStaff(member, organizationId)).thenReturn(true);

		assertThat(meetingService.findAll(member.getId(), null, null)).isEmpty();
		assertThat(meetingService.findAll(teamless.getId(), null, null)).isEmpty();

		verify(meetingRepository).findByOrganizationIdOrderByScheduledAtDesc(organizationId);
	}

	@Test
	void findAllWithoutAScopeListsAMentorsOwnMeetings() {
		when(domainLookupService.requireUser(mentorId)).thenReturn(namedUser(mentorId, "Leyla", UserRole.MENTOR));

		assertThat(meetingService.findAll(mentorId, null, null)).isEmpty();

		verify(meetingRepository).findByMentorIdOrderByScheduledAtDesc(mentorId);
	}

	/** An admin, who may change and look into any meeting. */
	@Test
	void aMenteeCancelsTheirTeamsMeetingAndTheMentorAndTeammatesHearWhyByMail() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(upcoming());
		AppUser canceller = teamMember(UUID.randomUUID());
		AppUser teammate = menteeOf(namedOrganization(organizationId, "Teknokent"));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(canceller.getId())).thenReturn(canceller);
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(organizationId))
				.thenReturn(List.of(canceller, teammate));
		cancelsForReal(meeting);

		MeetingResponse response = meetingService.cancel(meeting.getId(), canceller.getId(),
				new CancelMeetingRequest(MeetingCancelCategory.ILLNESS, "  Ateşim\nvar  "));

		assertThat(response.status()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(response.cancelCategory()).isEqualTo(MeetingCancelCategory.ILLNESS);
		assertThat(response.cancelNote()).isEqualTo("Ateşim var");
		assertThat(response.cancelledById()).isEqualTo(canceller.getId());
		assertThat(response.cancelledByName()).isEqualTo("Ece Öğrenci");
		assertThat(response.cancelledLate()).isFalse();
		verify(notificationService).createAndMail(argThat((AppUser user) -> user != null
				&& mentorId.equals(user.getId())), eq(NotificationCategory.MEETING_CHANGE),
				eq("Görüşme iptal edildi"), contains("Neden: Hastalık. Not: Ateşim var"),
				eq("/mentor-dashboard/calendar"), contains("Ateşim var"));
		verify(notificationService).createAndMail(eq(teammate), any(), any(), any(), eq("/mentorships?tab=active"),
				any());
		verify(notificationService, never()).createAndMail(eq(canceller), any(), any(), any(), any(), any());
		verify(meetingRepository, never()).deleteAll(any());
	}

	// An instant booking has no request and no creator; the mentor's cancel still reaches the startup.
	@Test
	void theMentorCancelsAnInstantBookingAndTheStartupHearsWhy() {
		Organization team = namedOrganization(organizationId, "Teknokent");
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setStartsAt(upcoming());
		slot.setDurationMinutes(45);
		Meeting meeting = Meeting.forInstantBooking(team, mentor(mentorId), slot, "Yatırım", "Sunuma bakalım");
		meeting.setId(UUID.randomUUID());
		AppUser member = menteeOf(team);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(organizationId)).thenReturn(List.of(member));
		cancelsForReal(meeting);

		MeetingResponse response = meetingService.cancel(meeting.getId(), mentorId,
				new CancelMeetingRequest(MeetingCancelCategory.ILLNESS, "Hastayım"));

		assertThat(response.status()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(response.instantBooking()).isTrue();
		verify(notificationService).createAndMail(eq(member), eq(NotificationCategory.MEETING_CHANGE), any(),
				contains("Hastayım"), eq("/mentorships?tab=active"), any());
	}

	@Test
	void aCancelInTheLastDayIsRecordedAsLate() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(Instant.now().plus(3, ChronoUnit.HOURS));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		cancelsForReal(meeting);

		MeetingResponse response = meetingService.cancel(meeting.getId(), mentorId,
				new CancelMeetingRequest(MeetingCancelCategory.EMERGENCY, null));

		assertThat(response.cancelledLate()).isTrue();
		assertThat(response.cancelNote()).isNull();
		ArgumentCaptor<Instant> at = ArgumentCaptor.forClass(Instant.class);
		ArgumentCaptor<Instant> lateBefore = ArgumentCaptor.forClass(Instant.class);
		verify(meetingRepository).cancelIfUpcoming(eq(meeting.getId()), any(), eq(MeetingCancelCategory.EMERGENCY),
				isNull(), at.capture(), lateBefore.capture());
		assertThat(Duration.between(at.getValue(), lateBefore.getValue())).isEqualTo(Duration.ofHours(24));
	}

	@Test
	void aSecondCancelChangesNothingAndTellsNoOneAgain() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.CANCELLED, 45);
		meeting.setScheduledAt(upcoming());
		meeting.setCancelCategory(MeetingCancelCategory.ILLNESS);
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));

		MeetingResponse response = meetingService.cancel(meeting.getId(), mentorId,
				new CancelMeetingRequest(MeetingCancelCategory.OTHER, null));

		assertThat(response.cancelCategory()).isEqualTo(MeetingCancelCategory.ILLNESS);
		verify(meetingRepository, never()).cancelIfUpcoming(any(), any(), any(), any(), any(), any());
		verifyNoInteractions(notificationService);
	}

	@Test
	void aCancelThatLosesTheRaceToTheStartIsAConflictAndTellsNoOne() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(upcoming());
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		when(meetingRepository.cancelIfUpcoming(any(), any(), any(), any(), any(), any())).thenReturn(0);

		assertThatThrownBy(() -> meetingService.cancel(meeting.getId(), mentorId,
				new CancelMeetingRequest(MeetingCancelCategory.OTHER, null)))
				.isInstanceOf(ConflictException.class);
		verifyNoInteractions(notificationService);
	}

	@Test
	void aMeetingThatHasStartedGoesToHeldOrNoShowInsteadOfCancel() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(Instant.now().minus(5, ChronoUnit.MINUTES));
		AppUser member = teamMember(UUID.randomUUID());
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);

		assertThatThrownBy(() -> meetingService.cancel(meeting.getId(), member.getId(),
				new CancelMeetingRequest(MeetingCancelCategory.OTHER, null)))
				.isInstanceOf(ConflictException.class);
		verify(meetingRepository, never()).cancelIfUpcoming(any(), any(), any(), any(), any(), any());
	}

	@Test
	void anotherMentorCannotCancelSomeoneElsesMeeting() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(upcoming());
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(otherMentorId)).thenReturn(mentor(otherMentorId));

		assertForbidden(() -> meetingService.cancel(meeting.getId(), otherMentorId,
				new CancelMeetingRequest(MeetingCancelCategory.OTHER, null)));
		verify(meetingRepository, never()).cancelIfUpcoming(any(), any(), any(), any(), any(), any());
	}

	@Test
	void aLongNoteIsClippedInTheAppButSentWholeByMail() {
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(upcoming());
		AppUser member = teamMember(UUID.randomUUID());
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(member.getId())).thenReturn(member);
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		cancelsForReal(meeting);
		String note = "a".repeat(500);

		meetingService.cancel(meeting.getId(), member.getId(),
				new CancelMeetingRequest(MeetingCancelCategory.OTHER, note));

		verify(notificationService).createAndMail(any(), any(), any(), argThat(body -> body.length() == 500),
				any(), contains(note));
	}

	@Test
	void theLateLineIsTwentyFourHoursFromTheCancelOnTheServiceClock() {
		Instant fixedNow = Instant.parse("2026-12-07T09:00:00Z");
		MeetingService onClock = new MeetingService(meetingRepository, mentorshipRequestRepository,
				domainLookupService, meetingFeedbackRepository, appUserRepository, notificationService,
				documentRequestService, new TranscriptBotCapacityService(meetingRepository, 2),
				new MentorCalendarGuard(meetingRepository, appUserRepository), eventPublisher, mentorMeetingTargets,
				startupAccessService, requestClosureService, consentService, Clock.fixed(fixedNow, ZoneOffset.UTC));
		Meeting meeting = namedMeeting(UUID.randomUUID(), organizationId, mentorId, "Gündem",
				MeetingStatus.SCHEDULED, 45);
		meeting.setScheduledAt(fixedNow.plus(Duration.ofHours(24)));
		when(meetingRepository.findById(meeting.getId())).thenReturn(Optional.of(meeting));
		when(domainLookupService.requireUser(mentorId)).thenReturn(mentor(mentorId));
		cancelsForReal(meeting);

		MeetingResponse response = onClock.cancel(meeting.getId(), mentorId,
				new CancelMeetingRequest(MeetingCancelCategory.SCHEDULE_CONFLICT, null));

		verify(meetingRepository).cancelIfUpcoming(eq(meeting.getId()), any(),
				eq(MeetingCancelCategory.SCHEDULE_CONFLICT), isNull(), eq(fixedNow),
				eq(fixedNow.plus(Duration.ofHours(24))));
		assertThat(response.cancelledLate()).as("exactly 24 h ahead is in time").isFalse();
	}

	@Test
	void anotherMentorOfTheSessionSeesACopyWasCancelledButNotWhoOrWhy() {
		List<Meeting> session = session();
		Meeting cancelledCopy = session.getLast();
		cancelledCopy.setStatus(MeetingStatus.CANCELLED);
		cancelledCopy.setCancelCategory(MeetingCancelCategory.ILLNESS);
		cancelledCopy.setCancelNote("Ateşim var");
		cancelledCopy.setCancelledBy(teamMember(UUID.randomUUID()));

		List<MeetingResponse> room = meetingService.findRoom(session.getFirst().getId(), mentorId);

		MeetingResponse copy = room.stream().filter(item -> item.id().equals(cancelledCopy.getId())).findFirst()
				.orElseThrow();
		assertThat(copy.cancelCategory()).isEqualTo(MeetingCancelCategory.ILLNESS);
		assertThat(copy.cancelNote()).isNull();
		assertThat(copy.cancelledByName()).isNull();
		assertThat(meetingService.findRoom(cancelledCopy.getId(), otherMentorId).stream()
				.filter(item -> item.id().equals(cancelledCopy.getId())).findFirst().orElseThrow().cancelNote())
				.isEqualTo("Ateşim var");
	}

	@Test
	void loggingAMeetingAsCancelledIsSentToTheCancelAction() {
		LogMeetingRequest cancelled = new LogMeetingRequest(mentorId, Instant.now().plus(1, ChronoUnit.DAYS), 45,
				null, null, null, MeetingStatus.CANCELLED, null, false);
		when(mentorshipRequestRepository.findById(requestId)).thenReturn(Optional.of(acceptedRequest()));

		assertThatThrownBy(() -> meetingService.logMeeting(requestId, cancelled))
				.isInstanceOf(InvalidRequestException.class);
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
	}

	private static Instant upcoming() {
		return Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
	}

	/** {@link #session()} two days ahead, with the guarded update cancelling the copy it is given. */
	private List<Meeting> upcomingSession() {
		List<Meeting> session = session();
		Instant at = upcoming();
		for (Meeting meeting : session) {
			meeting.setScheduledAt(at);
		}
		lenient().when(meetingRepository.findByCreatedByIdAndScheduledAt(mentorId, at)).thenReturn(session);
		cancelsForReal(session.toArray(Meeting[]::new));
		return session;
	}

	/** The guarded update as the database runs it: only a scheduled meeting that has not started changes. */
	private void cancelsForReal(Meeting... meetings) {
		Map<UUID, Meeting> byId = new HashMap<>();
		for (Meeting meeting : meetings) {
			byId.put(meeting.getId(), meeting);
		}
		lenient().when(meetingRepository.cancelIfUpcoming(any(), any(), any(), any(), any(), any()))
				.thenAnswer(invocation -> {
					Meeting meeting = byId.get(invocation.<UUID>getArgument(0));
					Instant at = invocation.getArgument(4);
					if (meeting.getStatus() != MeetingStatus.SCHEDULED || !meeting.getScheduledAt().isAfter(at)) {
						return 0;
					}
					meeting.setStatus(MeetingStatus.CANCELLED);
					meeting.setCancelledAt(at);
					meeting.setCancelledBy(invocation.getArgument(1));
					meeting.setCancelCategory(invocation.getArgument(2));
					meeting.setCancelNote(invocation.getArgument(3));
					meeting.setCancelledLate(meeting.getScheduledAt().isBefore(invocation.getArgument(5)));
					return 1;
				});
	}

	private UUID admin() {
		UUID id = UUID.randomUUID();
		when(domainLookupService.requireUser(id)).thenReturn(namedUser(id, "Yönetici", UserRole.ADMIN));
		return id;
	}
}
