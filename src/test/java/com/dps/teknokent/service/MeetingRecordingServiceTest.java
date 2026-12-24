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
import java.util.Objects;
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

	private static final String ROOM = "aaa-bbbb-ccc";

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
		return new RecordingCompletedEvent("google_meet", ROOM, meeting.getScheduledAt(),
				Objects.requireNonNull(meeting.getBotDispatchedAt()), List.of(meeting.getId()));
	}

	/** The provider's newest bot in the room, as {@link AssistantService#hadBotSince} would answer about it. */
	private void latestBotSentAt(Instant sentAt) {
		when(assistantService.hadBotSince(eq("google_meet"), eq(ROOM), any()))
				.thenAnswer(call -> !sentAt.isBefore(call.getArgument(2)));
	}

	private Meeting alsoInTheRoom(Instant start, Instant botSentAt) {
		Meeting other = new Meeting();
		other.setId(UUID.randomUUID());
		other.setMeetLink("https://meet.google.com/" + ROOM);
		other.setStatus(MeetingStatus.SCHEDULED);
		other.setScheduledAt(start);
		other.setDurationMinutes(60);
		other.setBotDispatchedAt(botSentAt);
		when(meetingRepository.findByMeetLinkContainingIgnoreCase(ROOM)).thenReturn(List.of(meeting, other));
		return other;
	}

	private static Instant minutesFromNow(int minutes) {
		return Instant.now().plus(minutes, ChronoUnit.MINUTES);
	}

	private void verifyBotStoppedOnce() {
		verify(assistantService, times(1)).stopBot("google_meet", ROOM);
	}

	private void verifyBotLeftInTheRoom() {
		verify(assistantService, never()).stopBot(anyString(), anyString());
	}

	private void verifyNotesFollowOnce() {
		verify(finisher, times(1)).finishLater(List.of(meeting.getId()), "google_meet", ROOM,
				TranscriptBotConstants.FLUSH_WAIT);
	}

	@Test
	void aCompletedMeetingsBotIsStoppedAndItsNotesFollowOnlyOnce() {
		latestBotSentAt(minutesFromNow(-32));

		service.onCompleted(completed());
		service.collectWaiting();

		verifyBotStoppedOnce();
		verifyNotesFollowOnce();
	}

	@Test
	void aBotThatCannotBeStoppedIsTriedAgainAndTheNotesFollowThen() {
		latestBotSentAt(minutesFromNow(-32));
		doThrow(new IllegalStateException("provider down")).doNothing().when(assistantService).stopBot("google_meet",
				ROOM);

		service.onCompleted(completed());
		verifyNoInteractions(finisher);

		service.collectWaiting();
		verifyNotesFollowOnce();
	}

	@Test
	void aProviderThatStillFailsADayLaterIsNoLongerAsked() {
		meeting.setScheduledAt(minutesFromNow(-25 * 60));
		latestBotSentAt(minutesFromNow(-32));
		doThrow(new IllegalStateException("provider down")).when(assistantService).stopBot("google_meet", ROOM);

		service.onCompleted(completed());
		service.collectWaiting();

		verifyBotStoppedOnce();
		verifyNoInteractions(finisher);
	}

	@Test
	void theBotStaysForTheNextMeetingWhileTheNotesOfThisOneFollow() {
		alsoInTheRoom(minutesFromNow(2), minutesFromNow(0));
		latestBotSentAt(minutesFromNow(-32));

		service.onCompleted(completed());

		verifyBotLeftInTheRoom();
		verifyNotesFollowOnce();
	}

	@Test
	void aBotThatAlsoHeardTheNextMeetingStaysThereAndItsWordsReachNobodyElse() {
		alsoInTheRoom(minutesFromNow(-5), minutesFromNow(-7));
		latestBotSentAt(minutesFromNow(-32));

		service.onCompleted(completed());

		verifyBotLeftInTheRoom();
		verifyNoInteractions(finisher);
	}

	@Test
	void theNextMeetingsOwnBotIsNeitherStoppedNorRead() {
		alsoInTheRoom(minutesFromNow(-5), null);
		latestBotSentAt(minutesFromNow(-4));

		service.onCompleted(completed());

		verifyBotLeftInTheRoom();
		verifyNoInteractions(finisher);
	}

	@Test
	void theBotLeavesWhenTheNextMeetingInTheRoomIsNotRecorded() {
		alsoInTheRoom(minutesFromNow(-1), null);
		latestBotSentAt(minutesFromNow(-32));

		service.onCompleted(completed());

		verifyBotStoppedOnce();
		verifyNoInteractions(finisher);
	}

	@Test
	void aMeetingThatTookOverAnEarlierMeetingsBotDoesNotGetThatMeetingsWords() {
		alsoInTheRoom(minutesFromNow(-90), minutesFromNow(-92)).setStatus(MeetingStatus.COMPLETED);
		latestBotSentAt(minutesFromNow(-92));

		service.onCompleted(completed());

		verifyBotStoppedOnce();
		verifyNoInteractions(finisher);
	}

	@Test
	void nextWeeksMeetingAndACancelledOneDoNotCountAsOthersInTheRoom() {
		Meeting nextWeek = alsoInTheRoom(minutesFromNow(7 * 24 * 60), minutesFromNow(0));
		Meeting cancelled = alsoInTheRoom(minutesFromNow(-5), minutesFromNow(-7));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		when(meetingRepository.findByMeetLinkContainingIgnoreCase(ROOM))
				.thenReturn(List.of(meeting, nextWeek, cancelled));
		latestBotSentAt(minutesFromNow(-32));

		service.onCompleted(completed());

		verifyBotStoppedOnce();
		verifyNotesFollowOnce();
	}
}
