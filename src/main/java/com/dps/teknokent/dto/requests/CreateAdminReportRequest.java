package com.dps.teknokent.dto.requests;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Raporlama → new official report: the programs (at least one, never "all"), the inclusive period, an optional note
 * printed as written, and whether the files carry per-mentor scores and the feedback comments.
 */
public record CreateAdminReportRequest(
		UUID actorId,
		@NotEmpty @Size(max = 20) List<@NotNull UUID> programIds,
		@NotNull LocalDate from,
		@NotNull LocalDate to,
		@Size(max = 2000) String note,
		boolean includeScores,
		boolean includeComments) {
}
