package com.dps.teknokent.dto.requests;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;

/** {@code confirmEnded}: the caller was told the meeting's slot is over and sends the bot anyway. */
public record AddBotRequest(
		@NotBlank String meetingUrl,
		@Nullable Boolean confirmEnded) {

	public AddBotRequest(String meetingUrl) {
		this(meetingUrl, null);
	}
}
