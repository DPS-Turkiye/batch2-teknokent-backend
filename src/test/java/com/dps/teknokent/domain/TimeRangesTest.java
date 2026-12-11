package com.dps.teknokent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.TimeRanges.Range;

class TimeRangesTest {

	private static final Instant TWO = Instant.parse("2026-12-15T11:00:00Z");

	private static Range hour(int hoursAfterTwo) {
		return Range.of(TWO.plusSeconds(3600L * hoursAfterTwo), 60);
	}

	@Test
	void joinsStretchesThatTouchOrOverlapAndKeepsTheOthersApart() {
		TimeRanges ranges = TimeRanges.of(List.of(hour(5), hour(1), hour(0), Range.of(TWO.plusSeconds(1800), 60)));

		assertThat(ranges.list()).containsExactly(new Range(TWO, TWO.plusSeconds(7200)), hour(5));
	}

	@Test
	void aShorterStretchInsideALongerOneDoesNotCutIt() {
		assertThat(TimeRanges.of(List.of(Range.of(TWO, 180), hour(1))).list()).containsExactly(Range.of(TWO, 180));
	}

	@Test
	void containsItsStartButNotItsEnd() {
		TimeRanges ranges = TimeRanges.of(List.of(hour(0)));

		assertThat(ranges.contains(TWO)).isTrue();
		assertThat(ranges.contains(TWO.plusSeconds(3599))).isTrue();
		assertThat(ranges.contains(TWO.plusSeconds(3600))).isFalse();
		assertThat(ranges.contains(TWO.minusSeconds(1))).isFalse();
	}

	@Test
	void addsOthersAndDropsWhatHasEnded() {
		TimeRanges both = TimeRanges.of(List.of(hour(0))).plus(TimeRanges.of(List.of(hour(3))));

		assertThat(both.list()).containsExactly(hour(0), hour(3));
		assertThat(both.endingAfter(TWO.plusSeconds(3600)).list()).containsExactly(hour(3));
	}

	@Test
	void readsBackWhatItWrote() {
		TimeRanges ranges = TimeRanges.of(List.of(hour(0), hour(3)));

		assertThat(ranges.format())
				.isEqualTo("2026-12-15T11:00:00Z/2026-12-15T12:00:00Z 2026-12-15T14:00:00Z/2026-12-15T15:00:00Z");
		assertThat(TimeRanges.parse(ranges.format()).list()).isEqualTo(ranges.list());
		assertThat(TimeRanges.NONE.format()).isEmpty();
		assertThat(TimeRanges.parse("").isEmpty()).isTrue();
	}
}
