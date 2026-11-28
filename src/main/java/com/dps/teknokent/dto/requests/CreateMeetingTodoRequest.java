package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateMeetingTodoRequest(
		@NotNull UUID organizationId,
		// Names the caller only on the proxy's service credentials; a signed-in caller is always themselves.
		UUID userId,
		@NotBlank @Size(max = 1000) String title) {
}
