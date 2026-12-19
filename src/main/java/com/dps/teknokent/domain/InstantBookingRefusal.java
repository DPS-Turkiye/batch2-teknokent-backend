package com.dps.teknokent.domain;

/** Why a startup cannot book a mentor's open time outright; the pause, the mentee limit and the cap have their own. */
public enum InstantBookingRefusal {

	/** The mentor has not turned instant booking on. */
	OFF("error.instantBookingOff", "INSTANT_BOOKING_OFF"),

	/** The time is less than a day away. */
	TOO_SOON("error.instantBookingTooSoon", "INSTANT_BOOKING_TOO_SOON"),

	/** The startup already holds an upcoming booking with this mentor. */
	ALREADY_HELD("error.instantBookingHeld", "INSTANT_BOOKING_HELD");

	private final String messageKey;
	private final String errorCode;

	InstantBookingRefusal(String messageKey, String errorCode) {
		this.messageKey = messageKey;
		this.errorCode = errorCode;
	}

	/** The text key for the startup that is refused. */
	public String messageKey() {
		return messageKey;
	}

	/** The stable {@code code} of that refusal, which the web app branches on. */
	public String errorCode() {
		return errorCode;
	}
}
