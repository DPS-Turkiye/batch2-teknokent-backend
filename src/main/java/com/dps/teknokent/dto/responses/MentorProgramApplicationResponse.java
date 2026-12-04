package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ProgramMentorStatus;

/** One program a mentor asked to join or belongs to, with that program coordinator's decision so far. */
public record MentorProgramApplicationResponse(
		UUID programId,
		String programName,
		ProgramMentorStatus status,
		Instant appliedAt,
		@Nullable Instant decidedAt) {
}
