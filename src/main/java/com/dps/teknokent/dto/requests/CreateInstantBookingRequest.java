package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A startup member books one of the mentor's open times outright. The startup is the caller's own, so the client
 * does not name it.
 *
 * @param topic what the meeting is about: one of the mentor's topics, or the startup's own few words
 * @param note  a short note for the mentor
 */
public record CreateInstantBookingRequest(
		@NotNull UUID slotId,
		@NotBlank @Size(max = 255) String topic,
		@NotBlank @Size(max = 500) String note) {
}
