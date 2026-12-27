package com.dps.teknokent.domain;

/** Where one person stands on the meeting assistant recording one meeting. */
public enum RecordingConsentKind {
	/** Asked, no answer yet; counts as a no. Also someone who was not coming and joins after all. */
	PENDING,
	ACCEPTED,
	DECLINED,
	/** Will not be in the meeting, so the assistant does not wait for them. */
	NOT_ATTENDING,
	/** Said yes before and took it back. */
	WITHDRAWN
}
