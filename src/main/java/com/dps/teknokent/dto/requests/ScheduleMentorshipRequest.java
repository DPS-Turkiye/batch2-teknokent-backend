package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ScheduleMentorshipRequest(
		// The caller; named only on the proxy's service credentials.
		UUID requesterId,
		@NotNull UUID slotId) {
}
