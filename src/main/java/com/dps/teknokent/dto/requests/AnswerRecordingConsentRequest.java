package com.dps.teknokent.dto.requests;

import com.dps.teknokent.domain.RecordingConsentKind;

import jakarta.validation.constraints.NotNull;

/**
 * The caller's own answer. {@code PENDING} takes back "I'm not coming". {@code textVersion} names the text that was
 * shown; {@code guestsExpected} says that someone without an account will be there.
 */
public record AnswerRecordingConsentRequest(
		@NotNull RecordingConsentKind answer,
		String textVersion,
		boolean guestsExpected) {
}
