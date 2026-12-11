package com.dps.teknokent.domain;

import java.time.Duration;

public final class TranscriptBotConstants {

	public static final int DISPATCH_LOOKBACK_HOURS = 1;
	public static final int DISPATCH_LOOKAHEAD_MINUTES = 2;
	public static final int DEFAULT_DURATION_MINUTES = 60;
	public static final int BOT_JOIN_LEAD_MINUTES = 5;
	public static final int DISPATCH_GRACE_MINUTES = 60;
	public static final int JOIN_GRACE_MINUTES = 3;
	public static final int SLOT_GRACE_MINUTES = 2;
	public static final int MAX_WAIT_FOR_ADMISSION_MS = 15 * 60 * 1000;
	/**
	 * Vexa (since 0.12.10) counts this as silence from the moment the bot is let in, not as an empty room after
	 * people leave. The bot arrives before the start, so the window has to outlast the wait for the first speaker;
	 * at 90 s the bot left every room before anyone came (Trello #154). It is also how long a finished meeting
	 * keeps its bot: Vexa 0.12 has no per-bot read, so {@link #EMPTY_ROOM} never sees who is in the room.
	 */
	public static final int MAX_TIME_LEFT_ALONE_MS = 15 * 60 * 1000;
	/** How long the watchdog lets a bot sit in a room after everyone it saw there has left. */
	public static final Duration EMPTY_ROOM = Duration.ofSeconds(90);
	/** A bot that left before anyone spoke is sent again at most this often for one meeting. */
	public static final int MAX_BOT_RESENDS = 3;
	/** How long a bot just stopped is given to hand over its last words before the transcript is read. */
	public static final Duration FLUSH_WAIT = Duration.ofSeconds(10);
	/** Too little of the slot is left to be worth sending a bot again. */
	public static final int RESEND_MIN_SLOT_LEFT_MINUTES = 5;

	private TranscriptBotConstants() {
	}
}
