package com.dps.teknokent.domain;

/**
 * Where a meeting stands in the coordinators' and admins' meetings list. PLANNED has not ended yet; UNCONFIRMED has
 * ended with nobody confirming it was held, so the list does not guess either way.
 */
public enum MeetingListStatus {
	PLANNED,
	HELD,
	UNCONFIRMED,
	NO_SHOW,
	CANCELLED
}
