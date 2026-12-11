package com.dps.teknokent.domain;

/** Why an accepted meeting was cancelled; one is required, a note is optional. */
public enum MeetingCancelCategory {
	SCHEDULE_CONFLICT,
	ILLNESS,
	EMERGENCY,
	NO_LONGER_NEEDED,
	OTHER
}
