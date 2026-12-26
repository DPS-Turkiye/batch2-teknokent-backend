package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PostMentorMessageRequest(
		// Ignored: the caller is always the signed-in account. Still accepted while clients send it.
		UUID mentorId,
		@NotBlank @Size(max = 5000) String message,
		// A file the caller has just uploaded, to send with the message; null for a plain message.
		UUID documentId) {
}
