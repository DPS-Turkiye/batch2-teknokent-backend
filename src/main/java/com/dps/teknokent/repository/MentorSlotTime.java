package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

public interface MentorSlotTime {

	Instant getStartsAt();

	int getDurationMinutes();

	/** The weekly rule that made the slot; null for one added by hand. */
	@Nullable
	UUID getRuleId();
}
