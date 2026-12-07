package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * A coordinator's grade on one team's copy of a program Ödev. Both fields are sent on every save, so a missing one
 * clears it; at least one of them must be given.
 */
public record GradeProgramAssignmentRequest(
		UUID actorId,
		@Min(0) @Max(100) Integer score,
		@Size(max = GradeProgramAssignmentRequest.MAX_NOTE) String note) {

	public static final int MAX_NOTE = 2000;
}
