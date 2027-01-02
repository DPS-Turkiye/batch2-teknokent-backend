package com.dps.teknokent.domain;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A task a mentor set a team, without what it says: coordinators only get counts of these. {@code programId} is the
 * program it was set in, null when nothing says so.
 */
public record MentorTask(
		UUID mentorId,
		UUID organizationId,
		@Nullable UUID programId,
		boolean completed,
		@Nullable LocalDate dueDate) {
}
