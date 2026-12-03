package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

/**
 * This week's availability check for the signed-in mentor: the week (Monday to Sunday, Europe/Istanbul), when they
 * last changed or confirmed their times in it, when they put the reminder away, and whether to ask them now.
 */
public record MentorAvailabilityWeekResponse(
		LocalDate weekStart,
		LocalDate weekEnd,
		@Nullable Instant confirmedAt,
		@Nullable Instant dismissedAt,
		boolean promptDue) {
}
