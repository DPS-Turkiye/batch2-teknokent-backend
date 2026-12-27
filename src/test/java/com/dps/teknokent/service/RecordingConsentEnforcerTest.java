package com.dps.teknokent.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.dps.teknokent.repository.MeetingRepository;

class RecordingConsentEnforcerTest {

	private static final String ROOM = "con-sent-abc";

	private final Instant now = Instant.parse("2026-12-25T09:00:00Z");
	private final UUID meeting = UUID.randomUUID();
	private final RecordingConsentService consentService = mock(RecordingConsentService.class);
	private final AssistantService assistantService = mock(AssistantService.class);
	private final MeetingRepository meetingRepository = mock(MeetingRepository.class);
	private final RecordingConsentEnforcer enforcer = new RecordingConsentEnforcer(consentService, assistantService,
			meetingRepository, Runnable::run);

	@Test
	void aChangedAnswerHidesTheRecordingFirstAndThenTakesTheBotOut() {
		when(consentService.blockedMeetings(eq(ROOM), any())).thenReturn(List.of(meeting));

		enforcer.onConsentChanged(new RecordingConsentChangedEvent("google_meet", ROOM));

		InOrder order = inOrder(consentService, meetingRepository, assistantService);
		order.verify(consentService).hideUntilAllAgree(eq(List.of(meeting)), any());
		order.verify(assistantService).stopBot("google_meet", ROOM);
		order.verify(meetingRepository).clearBotDispatched(eq(List.of(meeting)), any());
	}

	/** Still marked as sent, so the next tick finds it and tries again. */
	@Test
	void aBotTheProviderDidNotStopStaysHiddenAndIsNotForgotten() {
		when(consentService.isWatching(now)).thenReturn(true);
		when(consentService.blockedMeetings(ROOM, now)).thenReturn(List.of(meeting));
		when(assistantService.runningBotKeys()).thenReturn(Optional.of(Set.of("google_meet:" + ROOM)));
		doThrow(new IllegalStateException("down")).when(assistantService).stopBot("google_meet", ROOM);

		enforcer.recallBotsWithoutConsent(now);

		verify(consentService).hideUntilAllAgree(List.of(meeting), now);
		verify(meetingRepository, never()).clearBotDispatched(any(), any());
	}

	@Test
	void aRoomWhereEveryoneAgreesKeepsItsBot() {
		when(consentService.isWatching(now)).thenReturn(true);
		when(consentService.blockedMeetings(ROOM, now)).thenReturn(List.of());
		when(assistantService.runningBotKeys()).thenReturn(Optional.of(Set.of("google_meet:" + ROOM)));

		enforcer.recallBotsWithoutConsent(now);

		verify(assistantService, never()).stopBot(anyString(), anyString());
		verifyNoInteractions(meetingRepository);
	}

	@Test
	void withTheStepOffAndNothingWithdrawnTheProviderIsNotEvenAsked() {
		enforcer.recallBotsWithoutConsent(now);

		verifyNoInteractions(assistantService);
	}
}
