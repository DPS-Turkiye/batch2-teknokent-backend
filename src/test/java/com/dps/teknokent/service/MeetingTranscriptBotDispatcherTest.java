package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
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
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
class MeetingTranscriptBotDispatcherTest {

	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private AssistantService assistantService;

	private MeetingTranscriptBotDispatcher dispatcher;

	@BeforeEach
	void setUp() {
		dispatcher = new MeetingTranscriptBotDispatcher(meetingRepository, assistantService);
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
		Meeting meeting = meeting("https://meet.google.com/aaa-bbbb-ccc");
		when(meetingRepository.findByTranscribeRequestedTrueAndBotDispatchedAtIsNullAndStatusAndScheduledAtBetween(
				any(), any(), any())).thenReturn(List.of(meeting));
		when(assistantService.addBot(any())).thenThrow(
				HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", null, null, null));

		assertThat(dispatcher.dispatchDueMeetings(now)).isZero();
		verify(meetingRepository).markBotDispatched(List.of(meeting.getId()), now);
		verify(meetingRepository, never()).markEndedAtProvider(any(), any());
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
