package com.dps.teknokent.domain;

/**
 * Why a mentor takes no new request. {@link #PAUSED} and {@link #FULL} refuse a startup they do not work with yet;
 * {@link #MEETING_CAP} refuses a time, from any startup.
 */
public enum MentorRequestBlock {

	/** The mentor turned new requests off for now. */
	PAUSED("error.mentorPaused", "MENTOR_PAUSED"),

	/** As many startups as the mentor's limit allows. */
	FULL("error.mentorFull", "MENTOR_FULL"),

	/** The week or month of the time asked for already holds as many meetings as the mentor's cap. */
	MEETING_CAP("error.mentorMeetingCap", "MENTOR_MEETING_CAP");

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
