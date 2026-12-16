package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** {@code institution}: null only when it cannot be read, and the page then shows the program as before. */
public record ProgramDetailResponse(
		UUID id,
		String name,
		UUID coordinatorId,
		String coordinatorName,
		Instant createdAt,
		List<ProgramStartupRosterResponse> startups,
		List<ProgramMentorResponse> mentors,
		@Nullable ProgramInstitutionResponse institution) {
}
