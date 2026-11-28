package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateMeetingNoteRequest(
		// The meeting's startup; a signed-in caller may leave it out.
		UUID organizationId,
		// Names the caller only on the proxy's service credentials; a signed-in caller is always themselves.
		UUID userId,
		@NotNull @Size(max = 200000) String content) {
}
