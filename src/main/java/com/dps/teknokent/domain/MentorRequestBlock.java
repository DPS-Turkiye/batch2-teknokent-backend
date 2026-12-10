package com.dps.teknokent.domain;

/** Why a mentor takes no new request from a startup they do not work with yet. */
public enum MentorRequestBlock {

	/** The mentor turned new requests off for now. */
	PAUSED("error.mentorPaused", "MENTOR_PAUSED"),

	/** As many startups as the mentor's limit allows. */
	FULL("error.mentorFull", "MENTOR_FULL");

	private final String messageKey;
	private final String errorCode;

	MentorRequestBlock(String messageKey, String errorCode) {
		this.messageKey = messageKey;
		this.errorCode = errorCode;
	}

	/** The text key for someone whose request is refused. */
	public String messageKey() {
		return messageKey;
	}

	/** The stable {@code code} of that refusal, which the web app branches on. */
	public String errorCode() {
		return errorCode;
	}
}
