package com.dps.teknokent.domain;

/** Whether the meeting assistant may record a meeting. */
public enum RecordingConsentState {
	/** Someone has not answered yet. */
	WAITING,
	/** Everyone who comes said yes. */
	AGREED,
	/** Someone said no, or someone without an account is coming. */
	REFUSED,
	/** Someone took their yes back once the meeting had begun; final, and the notes are hidden. */
	WITHDRAWN
}
