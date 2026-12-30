package com.dps.teknokent.util;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.jspecify.annotations.Nullable;

/** Which sessions of two programs overlap. */
public final class SessionClashes {

	/** A session with no end time counts only while it starts, so it clashes with whatever is running then. */
	private static final Duration START_ONLY = Duration.ofMinutes(1);

	/**
	 * One session or event of a program, with the time it takes up.
	 *
	 * @param startsAt the start of the day for an all-day session
	 * @param endsAt   the end of the day for an all-day session
	 * @param hidden   in a week the coordinator hides from the team
	 */
	public record Session(String title, Instant startsAt, Instant endsAt, boolean allDay, boolean hidden) {

		public static Session of(String title, Instant startsAt, @Nullable Instant endsAt, boolean allDay,
				boolean hidden) {
			if (allDay) {
				Instant nextDay = startsAt.atZone(MeetingSlotTimes.APP_ZONE).plusDays(1).toInstant();
				return new Session(title, startsAt, nextDay, true, hidden);
			}
			return new Session(title, startsAt,
					endsAt != null && endsAt.isAfter(startsAt) ? endsAt : startsAt.plus(START_ONLY), false, hidden);
		}

		public boolean startOnly() {
			return endsAt.equals(startsAt.plus(START_ONLY));
		}

		private boolean overlaps(Session other) {
			return startsAt.isBefore(other.endsAt) && other.startsAt.isBefore(endsAt);
		}
	}

	public record Clash(Session first, Session second) {

		public boolean hidden() {
			return first.hidden() || second.hidden();
		}

		/** When both are on. */
		public Instant startsAt() {
			return first.startsAt().isAfter(second.startsAt()) ? first.startsAt() : second.startsAt();
		}
	}

	private SessionClashes() {
	}

	/** Every overlapping pair of one session from each list, soonest first. */
	public static List<Clash> between(List<Session> firsts, List<Session> seconds) {
		List<Clash> clashes = new ArrayList<>();
		for (Session first : firsts) {
			for (Session second : seconds) {
				if (first.overlaps(second)) {
					clashes.add(new Clash(first, second));
				}
			}
		}
		clashes.sort(Comparator.comparing(Clash::startsAt));
		return clashes;
	}
}
