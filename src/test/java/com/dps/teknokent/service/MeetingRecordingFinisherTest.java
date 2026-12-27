package com.dps.teknokent.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;

import com.dps.teknokent.domain.AiFeature;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MeetingReportResponse;
import com.dps.teknokent.dto.responses.TranscriptResponse;
import com.dps.teknokent.dto.responses.TranscriptSegmentResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MeetingRecordingFinisherTest {

	private static final String ROOM = "aaa-bbbb-ccc";
	private static final Instant START = Instant.parse("2026-12-09T07:00:00Z");

	@Mock
	private AssistantService assistantService;
	@Mock
	private MeetingAssistantShareService shareService;
	@Mock
	private TranscriptCleanupService transcriptCleanupService;
	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private AppUserRepository appUserRepository;
	@Mock
	private NotificationService notificationService;
	@Mock
	private RecordingConsentService consentService;
	@Mock
	private PlatformTransactionManager transactionManager;

	private final List<TranscriptSegmentResponse> heard = List
			.of(new TranscriptSegmentResponse("s1", "Ayşe", "Merhaba", "00:00"));
	private final AppUser mentor = user("Nihan Öztürk", UserRole.MENTOR, null);
	private final Organization team = team("Cohoo AI");
	private final AppUser mentee = user("Ayşe Kaya", UserRole.MENTEE, team);
	private final Meeting meeting = meeting(team);

	@BeforeEach
	void setUp() {
		when(transcriptCleanupService.clean(any())).thenAnswer(call -> call.getArgument(0));
		when(assistantService.getTranscript(eq("google_meet"), eq(ROOM), any(RecordingPart.class)))
				.thenReturn(new TranscriptResponse(heard));
		when(assistantService.generateMeetingReport(heard)).thenReturn(report());
		when(shareService.storeGeneratedTranscript(any(), any())).thenReturn(true);
		when(shareService.storeGeneratedReport(any(), any())).thenReturn(true);
		when(meetingRepository.findAllById(List.of(meeting.getId()))).thenReturn(List.of(meeting));
		when(appUserRepository.findByOrganizationIdInOrderByFullNameAsc(any())).thenReturn(List.of(mentee));
		knows(mentor, mentee);
	}

	@Test
	void storesTheTranscriptThenTheReportAndTellsTheMentorAndTheTeamWhereToFindThem() {
		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(shareService).storeGeneratedTranscript(meeting.getId(), heard);
		verify(shareService).storeGeneratedReport(meeting.getId(), report());
		verify(notificationService).createAndMail(eq(mentor), eq(NotificationCategory.GENERAL), anyString(),
				argThat(body -> body.contains("Cohoo AI") && body.contains("09.12.2026 10:00")),
				eq("/notes/" + meeting.getId()));
		verify(notificationService).createAndMail(eq(mentee), eq(NotificationCategory.GENERAL), anyString(),
				argThat(body -> body.contains("Nihan Öztürk")), eq("/notes/" + meeting.getId()));
	}

	@Test
	void tellsNobodyWhenTheBotHeardNothing() {
		when(assistantService.getTranscript(eq("google_meet"), eq(ROOM), any(RecordingPart.class)))
				.thenReturn(new TranscriptResponse(List.of()));

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(assistantService, never()).generateMeetingReport(any());
		verify(notificationService, never()).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void tellsNobodyAgainWhenTheNotesWereAlreadyStored() {
		when(shareService.storeGeneratedTranscript(any(), any())).thenReturn(false);
		when(shareService.storeGeneratedReport(any(), any())).thenReturn(false);

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(notificationService, never()).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void stillTellsPeopleAboutTheTranscriptWhenReportsAreOff() {
		finisher(TestAiFeatures.allOnExcept(AiFeature.MEETING_REPORT), Runnable::run)
				.finish(List.of(meeting.getId()), "google_meet", ROOM, Duration.ZERO);

		verify(assistantService, never()).generateMeetingReport(any());
		verify(notificationService, times(2)).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void stillTellsPeopleAboutTheTranscriptWhenTheReportFails() {
		when(assistantService.generateMeetingReport(heard)).thenThrow(new IllegalStateException("model down"));

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(notificationService, times(2)).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void aSessionsMentorHearsOnceAndEachTeamAboutItsOwnNotebook() {
		Organization otherTeam = team("Kubit");
		AppUser otherMentee = user("Can Demir", UserRole.MENTEE, otherTeam);
		Meeting otherMeeting = meeting(otherTeam);
		List<UUID> ids = List.of(meeting.getId(), otherMeeting.getId());
		when(meetingRepository.findAllById(ids)).thenReturn(List.of(meeting, otherMeeting));
		when(appUserRepository.findByOrganizationIdInOrderByFullNameAsc(any()))
				.thenReturn(List.of(mentee, otherMentee));
		knows(otherMentee);

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(ids, "google_meet", ROOM, Duration.ZERO);

		verify(notificationService).createAndMail(eq(mentor), any(), any(), any(), any());
		verify(notificationService).createAndMail(eq(mentee), any(), any(), any(),
				eq("/notes/" + meeting.getId()));
		verify(notificationService).createAndMail(eq(otherMentee), any(), any(), any(),
				eq("/notes/" + otherMeeting.getId()));
	}

	@Test
	void oneReaderWhoCannotBeToldDoesNotKeepTheOthersFromHearing() {
		when(notificationService.createAndMail(eq(mentor), any(), any(), any(), any()))
				.thenThrow(new IllegalStateException("mail down"));

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(notificationService).createAndMail(eq(mentee), any(), any(), any(), any());
	}

	@Test
	void readsAJustStoppedBotsTranscriptUntilItStopsGrowing() {
		List<TranscriptSegmentResponse> more = List.of(heard.get(0),
				new TranscriptSegmentResponse("s2", "Nihan", "Görüşürüz", "00:40"));
		when(assistantService.getTranscript(eq("google_meet"), eq(ROOM), any(RecordingPart.class))).thenReturn(
				new TranscriptResponse(heard),
				new TranscriptResponse(more), new TranscriptResponse(more));

		finisher(TestAiFeatures.allOn(), Runnable::run).finishLater(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ofMillis(2));

		verify(assistantService, times(3)).getTranscript(eq("google_meet"), eq(ROOM), any(RecordingPart.class));
		verify(shareService).storeGeneratedTranscript(meeting.getId(), more);
	}

	@Test
	void readsAgainWhenAJustStoppedBotsFirstReadIsEmptyOrFails() {
		when(assistantService.getTranscript(eq("google_meet"), eq(ROOM), any(RecordingPart.class)))
				.thenThrow(new IllegalStateException("provider busy"))
				.thenReturn(new TranscriptResponse(List.of()), new TranscriptResponse(heard));

		finisher(TestAiFeatures.allOn(), Runnable::run).finishLater(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ofMillis(2));

		verify(shareService).storeGeneratedTranscript(meeting.getId(), heard);
	}

	@Test
	void storesNothingWhenTheTranscriptCannotBeRead() {
		when(assistantService.getTranscript(eq("google_meet"), eq(ROOM), any(RecordingPart.class)))
				.thenThrow(new IllegalStateException("down"));

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(shareService, never()).storeGeneratedTranscript(any(), any());
		verify(notificationService, never()).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void oneSeatThatCannotBeWrittenDoesNotCostTheOthersTheirNotes() {
		Meeting otherMeeting = meeting(team);
		List<UUID> ids = List.of(meeting.getId(), otherMeeting.getId());
		when(meetingRepository.findAllById(ids)).thenReturn(List.of(meeting, otherMeeting));
		when(shareService.storeGeneratedTranscript(eq(meeting.getId()), any()))
				.thenThrow(new IllegalStateException("S3 down"));

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(ids, "google_meet", ROOM, Duration.ZERO);

		verify(shareService).storeGeneratedTranscript(otherMeeting.getId(), heard);
		verify(shareService).storeGeneratedReport(otherMeeting.getId(), report());
	}

	@Test
	void tellsOnlyApprovedTeamMembers() {
		AppUser pending = user("Bekleyen Üye", UserRole.MENTEE, team);
		pending.setStatus(UserAccountStatus.PENDING);
		when(appUserRepository.findByOrganizationIdInOrderByFullNameAsc(any())).thenReturn(List.of(mentee, pending));
		knows(pending);

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(notificationService, never()).createAndMail(eq(pending), any(), any(), any(), any());
		verify(notificationService).createAndMail(eq(mentee), any(), any(), any(), any());
	}

	@Test
	void aMeetingWithoutAMentorStillTellsItsTeam() {
		meeting.setMentor(null);

		finisher(TestAiFeatures.allOn(), Runnable::run).finish(List.of(meeting.getId()), "google_meet", ROOM,
				Duration.ZERO);

		verify(notificationService, times(1)).createAndMail(any(), any(), any(), any(), any());
		verify(notificationService).createAndMail(eq(mentee), any(), any(), any(), any());
	}

	@Test
	void aTeamsOwnMeetingInAnotherTeamsRoomGetsNoNotes() {
		Meeting borrowing = meeting(team("Other team"));
		borrowing.setMentor(null);
		borrowing.setMeetLink("https://meet.google.com/" + ROOM);
		meeting.setMeetLink("https://meet.google.com/" + ROOM);
		List<UUID> closed = List.of(meeting.getId(), borrowing.getId());
		when(meetingRepository.findAllById(closed)).thenReturn(List.of(meeting, borrowing));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase(ROOM)).thenReturn(List.of(meeting, borrowing));

		finisher(TestAiFeatures.allOn(), Runnable::run).finishLater(closed, "google_meet", ROOM, Duration.ZERO);

		verify(shareService).storeGeneratedTranscript(meeting.getId(), heard);
		verify(shareService, never()).storeGeneratedTranscript(eq(borrowing.getId()), any());
		verify(shareService, never()).storeGeneratedReport(eq(borrowing.getId()), any());
	}

	@Test
	void doesNothingWhenNoMeetingWasClosed() {
		finisher(TestAiFeatures.allOn(), Runnable::run).finishLater(List.of(), "google_meet", ROOM, Duration.ZERO);

		verify(assistantService, never()).getTranscript(any(), any(), any(RecordingPart.class));
	}

	private MeetingRecordingFinisher finisher(AiFeatures aiFeatures, Executor executor) {
		return new MeetingRecordingFinisher(assistantService, shareService, transcriptCleanupService, aiFeatures,
				meetingRepository, appUserRepository, notificationService, consentService, executor,
				transactionManager);
	}

	private void knows(AppUser... users) {
		for (AppUser user : users) {
			when(appUserRepository.findById(user.getId())).thenReturn(Optional.of(user));
		}
	}

	private Meeting meeting(Organization organization) {
		Meeting created = new Meeting();
		created.setId(UUID.randomUUID());
		created.setOrganization(organization);
		created.setMentor(mentor);
		created.setScheduledAt(START);
		return created;
	}

	private static Organization team(String name) {
		Organization organization = new Organization();
		organization.setId(UUID.randomUUID());
		organization.setName(name);
		return organization;
	}

	private static AppUser user(String name, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setRole(role);
		user.setOrganization(organization);
		return user;
	}

	private static MeetingReportResponse report() {
		return new MeetingReportResponse(
				"Mentorluk Görüşmesi", "2026-12-09", "Ürün", "Özet",
				List.of(), List.of(), List.of(), List.of(), List.of(), "gemini");
	}
}
