package com.dps.teknokent.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Stretches of time in order, with the ones that touch or overlap joined: 14:00-15:00 and 15:00-16:00 are one. */
public final class TimeRanges {

	public record Range(Instant start, Instant end) {

		public static Range of(Instant start, int minutes) {
			return new Range(start, start.plus(Duration.ofMinutes(minutes)));
		}
	}

	public static final TimeRanges NONE = new TimeRanges(List.of());

	private final List<Range> ranges;

	private TimeRanges(List<Range> ranges) {
		this.ranges = ranges;
	}

	public static TimeRanges of(Collection<Range> ranges) {
		List<Range> joined = new ArrayList<>();
		for (Range range : ranges.stream().sorted(Comparator.comparing(Range::start)).toList()) {
			Range last = joined.isEmpty() ? null : joined.getLast();
			if (last == null || range.start().isAfter(last.end())) {
				joined.add(range);
			} else if (range.end().isAfter(last.end())) {
				joined.set(joined.size() - 1, new Range(last.start(), range.end()));
			}
		}
		return new TimeRanges(List.copyOf(joined));
	}

	public List<Range> list() {
		return ranges;
	}

	public boolean isEmpty() {
		return ranges.isEmpty();
	}

	public boolean contains(Instant moment) {
		return ranges.stream().anyMatch(range -> !moment.isBefore(range.start()) && moment.isBefore(range.end()));
	}

	public TimeRanges plus(TimeRanges others) {
		return of(Stream.concat(ranges.stream(), others.ranges.stream()).toList());
	}

	public TimeRanges endingAfter(Instant moment) {
		return new TimeRanges(ranges.stream().filter(range -> range.end().isAfter(moment)).toList());
	}

	/** "start/end start/end ..." for a text column; {@link #parse} reads it back. */
	public String format() {
		return ranges.stream().map(range -> range.start() + "/" + range.end()).collect(Collectors.joining(" "));
	}

	public static TimeRanges parse(String text) {
		if (text.isBlank()) {
			return NONE;
		}
		return of(Arrays.stream(text.split(" ")).map(range -> {
			int slash = range.indexOf('/');
			return new Range(Instant.parse(range.substring(0, slash)), Instant.parse(range.substring(slash + 1)));
		}).toList());
	}
}
