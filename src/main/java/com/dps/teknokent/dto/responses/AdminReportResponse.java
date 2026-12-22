package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** A saved official report as the Raporlama list shows it; {@code createdBy} is null once that account is gone. */
public record AdminReportResponse(
		UUID id,
		String programNames,
		LocalDate from,
		LocalDate to,
		@Nullable String note,
		boolean includeScores,
		boolean includeComments,
		@Nullable String createdBy,
		Instant createdAt) {
}
