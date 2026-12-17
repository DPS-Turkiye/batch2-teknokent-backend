package com.dps.teknokent.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/** The stretch of time a mentor's meeting cap counts over, in Turkey's calendar: a week starts on Monday. */
public enum MeetingCapPeriod {

	WEEK,
	MONTH;

	/** The first day of the period that holds {@code day}. */
	public LocalDate startOf(LocalDate day) {
		return this == WEEK
				? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
				: day.withDayOfMonth(1);
	}

	/** The first day of the period after the one that starts on {@code start}. */
	public LocalDate next(LocalDate start) {
		return this == WEEK ? start.plusWeeks(1) : start.plusMonths(1);
	}
}
