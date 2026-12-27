package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.dto.responses.AddBotResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
class MeetingTranscriptBotDispatcherTest {

	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private AssistantService assistantService;
	@Mock
	private RecordingConsentService consentService;

	private MeetingTranscriptBotDispatcher dispatcher;

	@BeforeEach
	void setUp() {
		dispatcher = new MeetingTranscriptBotDispatcher(meetingRepository, assistantService, consentService);
	}

	@Test
	void sendsOneBotPerMeetLinkAndMarksCopiesDispatched() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting first = meeting("https://meet.google.com/aaa-bbbb-ccc");
		Meeting copy = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(first, copy));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));
		when(meetingRepository.markBotDispatched(any(), any())).thenReturn(2);

		int sent = dispatcher.dispatchDueMeetings(now);

		assertThat(sent).isEqualTo(1);
		ArgumentCaptor<AddBotRequest> captor = ArgumentCaptor.forClass(AddBotRequest.class);
		verify(assistantService).addBot(captor.capture());
		assertThat(captor.getValue().meetingUrl()).isEqualTo("https://meet.google.com/aaa-bbbb-ccc");
		verify(meetingRepository).markBotDispatched(List.of(first.getId(), copy.getId()), now);
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void sendsNoBotForATeamsOwnMeetingInARoomWhereAMentorMeetsAnotherTeam() {
		String room = "https://meet.google.com/aaa-bbbb-ccc";
		Meeting own = meeting(room);
		Meeting mentored = meeting(room);
		mentored.setMentor(new AppUser());
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(own));
		when(meetingRepository.findByMeetLinkContainingIgnoreCase("aaa-bbbb-ccc")).thenReturn(List.of(own, mentored));

		assertThat(dispatcher.dispatchDueMeetings(own.getScheduledAt())).isZero();

		verify(assistantService, never()).addBot(any());
	}

	@Test
	void onlyLooksBackOneHourSoAStaleSlotStopsRetrying() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of());

		dispatcher.dispatchDueMeetings(now);

		ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
		ArgumentCaptor<Instant> until = ArgumentCaptor.forClass(Instant.class);
		verify(meetingRepository).findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), from.capture(), until.capture());
		assertThat(from.getValue()).isEqualTo(Instant.parse("2026-09-02T11:00:00Z"));
		assertThat(until.getValue()).isEqualTo(Instant.parse("2026-09-02T12:02:00Z"));
	}

	@Test
	void leavesMeetingsUndispatchedWhenTheProviderFailsTemporarily() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(new IllegalStateException("provider down"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository, never()).markBotDispatched(any(), any());
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void recordsTheMeetingAsDispatchedWhenTheProviderAlreadyHasABotThere() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = refusedWith409(now, "google_meet:aaa-bbbb-ccc");

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository).markBotDispatched(List.of(meeting.getId()), now);
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
		verify(assistantService, never()).stopBot(anyString(), anyString());
	}

	@Test
	void aBusyBotAccountIsNotADispatchAndTheMeetingIsTriedAgainNextTick() {
		Instant now = Instant.parse("2026-09-02T11:58:00Z");
		Meeting meeting = refusedWith409(now, "google_meet:xvc-cprv-bct");
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, "xvc-cprv-bct"))
				.thenReturn(List.of(bookedRecording("https://meet.google.com/xvc-cprv-bct", now)));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		assertThat(dispatcher.dispatchDueMeetings(now.plusSeconds(30))).isZero();

		verify(meetingRepository, never()).markBotDispatched(any(), any());
		verify(assistantService, times(2)).addBot(any());
		// The other room is a booked recording that is on now, so its bot keeps the account.
		verify(assistantService, never()).stopBot(anyString(), anyString());
		assertThat(meeting.getBotDispatchedAt()).isNull();
	}

	@Test
	void callsBackABotLeftInAnOldMeetingSoTheBookedRecordingCanStart() {
		// 9 Dec: a bot sent by hand to a 5 Dec link held the only bot account when the 18:00 meeting's bot was due.
		Instant now = Instant.parse("2026-09-02T11:58:00Z");
		refusedWith409(now, "google_meet:xvc-cprv-bct");
		Meeting old = meeting("https://meet.google.com/xvc-cprv-bct");
		old.setScheduledAt(now.minus(4, ChronoUnit.DAYS));
		old.setTranscribeRequested(false);
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, "xvc-cprv-bct"))
				.thenReturn(List.of(old));

		dispatcher.dispatchDueMeetings(now);

		verify(assistantService).stopBot("google_meet", "xvc-cprv-bct");
		verify(meetingRepository, never()).markBotDispatched(any(), any());
	}

	@Test
	void aBookedRecordingOutranksAHandSentBotInACallWithRecordingOff() {
		Instant now = Instant.parse("2026-09-02T11:58:00Z");
		refusedWith409(now, "google_meet:xvc-cprv-bct");
		Meeting live = meeting("https://meet.google.com/xvc-cprv-bct");
		live.setScheduledAt(now.minus(10, ChronoUnit.MINUTES));
		live.setTranscribeRequested(false);
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, "xvc-cprv-bct"))
				.thenReturn(List.of(live));

		dispatcher.dispatchDueMeetings(now);

		verify(assistantService).stopBot("google_meet", "xvc-cprv-bct");
	}

	@Test
	void aBotInARoomWithNoMentonMeetingIsCalledBackToo() {
		Instant now = Instant.parse("2026-09-02T11:58:00Z");
		refusedWith409(now, "google_meet:zzz-yyyy-xxx");
		when(meetingRepository.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, "zzz-yyyy-xxx"))
				.thenReturn(List.of());

		dispatcher.dispatchDueMeetings(now);

		verify(assistantService).stopBot("google_meet", "zzz-yyyy-xxx");
	}

	@Test
	void aBotThatCannotBeCalledBackLeavesTheMeetingWaitingForTheNextTick() {
		Instant now = Instant.parse("2026-09-02T11:58:00Z");
		refusedWith409(now, "google_meet:xvc-cprv-bct");
		doThrow(new IllegalStateException("provider down")).when(assistantService)
				.stopBot("google_meet", "xvc-cprv-bct");

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository, never()).markBotDispatched(any(), any());
	}

	@Test
	void aRefusedSendWithTheRunningBotsUnknownIsTriedAgainNextTick() {
		Instant now = Instant.parse("2026-09-02T11:58:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(
				HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", null, null, null));
		when(assistantService.runningBotKeys()).thenReturn(Optional.empty())
				.thenThrow(new IllegalStateException("provider down"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		assertThat(dispatcher.dispatchDueMeetings(now.plusSeconds(30))).isZero();

		verify(meetingRepository, never()).markBotDispatched(any(), any());
		verify(assistantService, never()).stopBot(anyString(), anyString());
	}

	private Meeting refusedWith409(Instant now, String runningBot) {
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		meeting.setScheduledAt(now.plus(2, ChronoUnit.MINUTES));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(
				HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", null, null, null));
		when(assistantService.runningBotKeys()).thenReturn(Optional.of(Set.of(runningBot)));
		return meeting;
	}

	private static Meeting bookedRecording(String meetLink, Instant now) {
		Meeting booked = meeting(meetLink);
		booked.setScheduledAt(now.minus(15, ChronoUnit.MINUTES));
		booked.setBotDispatchedAt(now.minus(17, ChronoUnit.MINUTES));
		return booked;
	}

	@Test
	void stopsRetryingWhenTheMeetingHasAlreadyEndedAtTheProvider() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(new IllegalStateException("The meeting has ended"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository).markEndedAtProvider(List.of(meeting.getId()), now);
		verify(meetingRepository, never()).markBotDispatched(any(), any());
	}

	@Test
	void retriesWhenTheProviderCannotFindAnEmptyRoomYet() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(new IllegalStateException("404 meeting not found"));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository, never()).markBotDispatched(any(), any());
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
	}

	@Test
	void stillSendsTheBotWhenTheMeetingAlreadyStarted() {
		Instant now = Instant.parse("2026-09-02T12:20:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		meeting.setScheduledAt(Instant.parse("2026-09-02T12:00:00Z"));
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));
		when(meetingRepository.markBotDispatched(any(), any())).thenReturn(1);

		assertThat(dispatcher.dispatchDueMeetings(now)).isEqualTo(1);
		verify(meetingRepository).markBotDispatched(List.of(meeting.getId()), now);
	}

	@Test
	void callsTheBotBackWhenEveryMeetingInTheRoomWasCancelledWhileItWasOnItsWay() {
		Instant now = Instant.parse("2026-09-02T11:56:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenReturn(
				new AddBotResponse("bot-1", "google_meet", "aaa-bbbb-ccc", "joining", "Mentor Bot"));
		when(meetingRepository.markBotDispatched(any(), any())).thenReturn(0);

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(assistantService).stopBot("google_meet", "aaa-bbbb-ccc");
	}

	@Test
	void skipsMeetingsThatHaveAlreadyEnded() {
		Instant now = Instant.parse("2026-09-02T13:05:00Z");
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(assistantService, never()).addBot(any());
	}

	@Test
	void skipsMeetingsWithoutAMeetLink() {
		Instant now = Instant.parse("2026-09-02T12:00:00Z");
		Meeting meeting = meeting(null);
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(assistantService, never()).addBot(any());
	}

	private static Meeting meeting(String meetLink) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMeetLink(meetLink);
		meeting.setTranscribeRequested(true);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setScheduledAt(Instant.parse("2026-09-02T12:00:00Z"));
		meeting.setDurationMinutes(60);
		return meeting;
	}
}
