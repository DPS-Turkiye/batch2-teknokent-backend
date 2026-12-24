package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MeetingRecordingServiceTest {

	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private AssistantService assistantService;
	@Mock
	private MeetingService meetingService;
	@Mock
	private MeetingRecordingFinisher finisher;
	@Mock
	private MeetingRepository meetingRepository;
	private MeetingRecordingService service;

	private final UUID mentorId = UUID.randomUUID();
	private final Meeting meeting = new Meeting();

	@BeforeEach
	void setUp() {
		service = new MeetingRecordingService(domainLookupService, assistantService, meetingService, finisher,
				meetingRepository, Runnable::run);
		AppUser mentor = new AppUser();
		mentor.setId(mentorId);
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor);
		meeting.setMeetLink("https://meet.google.com/aaa-bbbb-ccc");
		meeting.setTranscribeRequested(true);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setScheduledAt(Instant.now().minus(30, ChronoUnit.MINUTES));
		meeting.setBotDispatchedAt(Instant.now().minus(32, ChronoUnit.MINUTES));
		when(domainLookupService.requireMeeting(meeting.getId())).thenReturn(meeting);
		when(meetingService.markBotStopped("aaa-bbbb-ccc")).thenReturn(List.of(meeting.getId()));
	}

	@Test
	void stopsTheBotAndFinishesTheNotesOnceItHasHandedOverItsLastWords() {
		service.finishByMentor(meeting.getId(), mentorId);

		verify(assistantService).stopBot("google_meet", "aaa-bbbb-ccc");
		verify(finisher).finishLater(List.of(meeting.getId()), "google_meet", "aaa-bbbb-ccc",
				TranscriptBotConstants.FLUSH_WAIT);
	}

	@Test
	void onlyTheMeetingsMentorMayEndItsRecording() {
		assertThatThrownBy(() -> service.finishByMentor(meeting.getId(), UUID.randomUUID()))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refused -> org.assertj.core.api.Assertions.assertThat(refused.getStatusCode())
								.isEqualTo(HttpStatus.FORBIDDEN));

		verifyNoInteractions(assistantService, finisher);
	}

	@Test
	void leavesAMeetingWithoutABotAsItIs() {
		meeting.setBotDispatchedAt(null);

		service.finishByMentor(meeting.getId(), mentorId);

		verifyNoInteractions(assistantService, finisher);
	}

	@Test
	void leavesAMeetingThatHasNotStartedAsItIs() {
		meeting.setScheduledAt(Instant.now().plus(5, ChronoUnit.MINUTES));

		service.finishByMentor(meeting.getId(), mentorId);

		verifyNoInteractions(assistantService, finisher);
	}

	@Test
	void doesNothingTheSecondTimeOnceTheMeetingIsClosed() {
		meeting.setStatus(MeetingStatus.COMPLETED);

		service.finishByMentor(meeting.getId(), mentorId);

		verifyNoInteractions(assistantService, finisher);
	}

	@Test
	void leavesAnUnrecordedMeetingAsItIs() {
		meeting.setTranscribeRequested(false);

		service.finishByMentor(meeting.getId(), mentorId);

		verifyNoInteractions(assistantService, finisher);
	}

	@Test
	void keepsTheMeetingOpenWhenItsBotCannotBeStopped() {
		doThrow(new IllegalStateException("provider down")).when(assistantService).stopBot("google_meet",
				"aaa-bbbb-ccc");

		service.finishByMentor(meeting.getId(), mentorId);

		verify(meetingService, never()).markBotStopped(any());
		verifyNoInteractions(finisher);
	}

	@Test
	void aStopFromTheAssistantPageAlsoFinishesTheNotes() {
		UUID caller = UUID.randomUUID();
		when(assistantService.stopBot(caller, "google_meet", "aaa-bbbb-ccc")).thenReturn(
				new AssistantService.StoppedRoom("google_meet", "aaa-bbbb-ccc", List.of(meeting.getId())));

		service.stopByParticipant(caller, "google_meet", "aaa-bbbb-ccc");

		verify(finisher).finishLater(List.of(meeting.getId()), "google_meet", "aaa-bbbb-ccc",
				TranscriptBotConstants.FLUSH_WAIT);
	}

	private RecordingCompletedEvent completed() {
		return new RecordingCompletedEvent("google_meet", "aaa-bbbb-ccc", List.of(meeting.getId()));
	}

	private void nextSessionInTheRoom(Instant start, Instant botSentAt) {
		Meeting next = new Meeting();
		next.setId(UUID.randomUUID());
		next.setMeetLink("https://meet.google.com/aaa-bbbb-ccc");
		next.setStatus(MeetingStatus.SCHEDULED);
		next.setScheduledAt(start);
		next.setDurationMinutes(60);
		next.setBotDispatchedAt(botSentAt);
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, "aaa-bbbb-ccc"))
				.thenReturn(List.of(next));
	}

	private void verifyNotesFollowOnce() {
		verify(finisher, times(1)).finishLater(List.of(meeting.getId()), "google_meet", "aaa-bbbb-ccc",
				TranscriptBotConstants.FLUSH_WAIT);
	}

	@Test
	void aCompletedMeetingsBotIsStoppedAndItsNotesFollowOnlyOnce() {
		service.onCompleted(completed());
		service.collectWaiting();

		verify(assistantService, times(1)).stopBot("google_meet", "aaa-bbbb-ccc");
		verifyNotesFollowOnce();
	}

	@Test
	void aBotThatCannotBeStoppedIsTriedAgainAndTheNotesFollowThen() {
		doThrow(new IllegalStateException("provider down")).doNothing().when(assistantService).stopBot("google_meet",
				"aaa-bbbb-ccc");

		service.onCompleted(completed());
		verifyNoInteractions(finisher);

		service.collectWaiting();
		verifyNotesFollowOnce();
	}

	@Test
	void completingAnEarlierMeetingLeavesTheSharedBotToTheMeetingThatIsOnNow() {
		nextSessionInTheRoom(Instant.now().minus(5, ChronoUnit.MINUTES), Instant.now().minus(7, ChronoUnit.MINUTES));
		when(assistantService.hadBotSince(eq("google_meet"), eq("aaa-bbbb-ccc"), any())).thenReturn(false);

		service.onCompleted(completed());

		verify(assistantService, never()).stopBot(anyString(), anyString());
		verifyNotesFollowOnce();
	}

	@Test
	void anEarlierMeetingNeverGetsTheTranscriptOfTheNextMeetingsOwnBot() {
		nextSessionInTheRoom(Instant.now().minus(5, ChronoUnit.MINUTES), Instant.now().minus(7, ChronoUnit.MINUTES));
		when(assistantService.hadBotSince(eq("google_meet"), eq("aaa-bbbb-ccc"), any())).thenReturn(true);

		service.onCompleted(completed());

		verify(assistantService, never()).stopBot(anyString(), anyString());
		verifyNoInteractions(finisher);
	}

	@Test
	void aLaterMeetingInTheRoomWithNoBotOfItsOwnDoesNotKeepTheBotThere() {
		nextSessionInTheRoom(Instant.now().plus(3, ChronoUnit.MINUTES), null);

		service.onCompleted(completed());

		verify(assistantService).stopBot("google_meet", "aaa-bbbb-ccc");
		verifyNotesFollowOnce();
	}

	@Test
	void nextWeeksMeetingInTheRoomDoesNotKeepTheBotThere() {
		nextSessionInTheRoom(Instant.now().plus(7, ChronoUnit.DAYS), Instant.now());

		service.onCompleted(completed());

		verify(assistantService).stopBot("google_meet", "aaa-bbbb-ccc");
		verifyNotesFollowOnce();
	}
}
