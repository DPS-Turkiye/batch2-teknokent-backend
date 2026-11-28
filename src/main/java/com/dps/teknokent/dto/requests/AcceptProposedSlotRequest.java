package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AcceptProposedSlotRequest(
		// The caller; named only on the proxy's service credentials.
		UUID requesterId,
		@NotBlank @Size(max = 32) String selectedSlot) {
}
