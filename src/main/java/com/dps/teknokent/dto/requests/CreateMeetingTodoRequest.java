package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateMeetingTodoRequest(
		// The meeting's startup; a signed-in caller may leave it out.
		UUID organizationId,
		// Names the caller only on the proxy's service credentials; a signed-in caller is always themselves.
		UUID userId,
		@NotBlank @Size(max = 1000) String title) {
}
