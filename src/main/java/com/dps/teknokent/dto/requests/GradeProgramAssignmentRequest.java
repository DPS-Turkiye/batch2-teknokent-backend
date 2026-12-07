package com.dps.teknokent.dto.requests;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;

/**
 * A coordinator's grade on one team's copy of a program Ödev. Both fields are sent on every save, so a missing one
 * clears it; at least one of them must be given. The score is read as a decimal so that a fraction (87.9) is refused
 * rather than cut to a whole number, as reading it straight into an integer would.
 */
public record GradeProgramAssignmentRequest(
		UUID actorId,
		@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 0) BigDecimal score,
		@Size(max = GradeProgramAssignmentRequest.MAX_NOTE) String note) {

	public static final int MAX_NOTE = 2000;
}
