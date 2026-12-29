package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import com.dps.teknokent.util.SessionClashes.Session;

class SessionClashesTest {

	@Test
	void sessionsThatOverlapClashAndOnesThatOnlyTouchDoNot() {
		Session evening = timed("2027-01-11T18:00", "2027-01-11T20:00");

		assertThat(clashes(evening, timed("2027-01-11T19:00", "2027-01-11T21:00"))).isTrue();
		assertThat(clashes(evening, timed("2027-01-11T18:30", "2027-01-11T19:00"))).isTrue();
		assertThat(clashes(evening, timed("2027-01-11T20:00", "2027-01-11T21:00"))).isFalse();
		assertThat(clashes(evening, timed("2027-01-12T18:00", "2027-01-12T20:00"))).isFalse();
	}

	@Test
	void aSessionWithoutAnEndClashesWithWhatRunsWhenItStarts() {
		Session evening = timed("2027-01-11T18:00", "2027-01-11T20:00");

		assertThat(clashes(evening, timed("2027-01-11T18:00", null))).isTrue();
		assertThat(clashes(evening, timed("2027-01-11T19:59", null))).isTrue();
		assertThat(clashes(evening, timed("2027-01-11T17:00", null))).isFalse();
		assertThat(clashes(evening, timed("2027-01-11T20:00", null))).isFalse();
	}

	@Test
	void anAllDaySessionClashesWithEverythingOnItsDayInIstanbul() {
		Session wholeDay = Session.of("Bootcamp", at("2027-01-11T00:00"), null, true, false);

		assertThat(clashes(wholeDay, timed("2027-01-11T23:30", null))).isTrue();
		assertThat(clashes(wholeDay, Session.of("Demo", at("2027-01-11T00:00"), null, true, false))).isTrue();
		assertThat(clashes(wholeDay, timed("2027-01-12T00:00", "2027-01-12T01:00"))).isFalse();
	}

	@Test
	void clashesComeSoonestFirstAndAreHiddenWhenEitherSessionIs() {
		Session late = timed("2027-01-18T18:00", "2027-01-18T20:00");
		Session early = Session.of("Gizli", at("2027-01-11T18:00"), at("2027-01-11T20:00"), false, true);

		var clashes = SessionClashes.between(List.of(late, early),
				List.of(timed("2027-01-18T19:00", null), timed("2027-01-11T19:00", null)));

		assertThat(clashes).extracting(clash -> clash.startsAt())
				.containsExactly(at("2027-01-11T19:00"), at("2027-01-18T19:00"));
		assertThat(clashes).extracting(clash -> clash.hidden()).containsExactly(true, false);
	}

	private static boolean clashes(Session one, Session other) {
		boolean clash = !SessionClashes.between(List.of(one), List.of(other)).isEmpty();
		assertThat(SessionClashes.between(List.of(other), List.of(one)).isEmpty()).isEqualTo(!clash);
		return clash;
	}

	private static Session timed(String start, @Nullable String end) {
		return Session.of("Oturum", at(start), end == null ? null : at(end), false, false);
	}

	private static Instant at(String local) {
		return LocalDateTime.parse(local).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	}
}
