package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.RecordingConsentKind;
import com.dps.teknokent.domain.RecordingConsentState;

/**
 * Where a meeting stands on the assistant's consent, for one of its participants. {@code required} is false while the
 * consent step is switched off. {@code people} is filled for the meeting's mentor only; others see the state without
 * who said what.
 */
public record RecordingConsentResponse(
		UUID meetingId,
		boolean required,
		String textVersion,
		RecordingConsentState state,
		boolean guestsExpected,
		@Nullable RecordingConsentKind myAnswer,
		boolean myGuestsExpected,
		boolean canAnswer,
		boolean canWithdraw,
		List<Person> people) {

	public record Person(UUID userId, String fullName, RecordingConsentKind answer, boolean guestsExpected,
			@Nullable Instant answeredAt) {
	}
}
