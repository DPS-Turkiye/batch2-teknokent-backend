package com.dps.teknokent.service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.service.AdminReportContent.Count;
import com.dps.teknokent.service.AdminReportContent.MeetingRow;
import com.dps.teknokent.service.AdminReportContent.TeamRow;

/** Figures an official report adds up from its own rows, so the PDF and the Excel file cannot disagree on them. */
final class AdminReportFigures {

	private AdminReportFigures() {
	}

	/** Requests made and meetings held in one month. */
	record Month(YearMonth month, int requests, int held) {
	}

	/** Every meeting once, also one that counts in two of the programs. */
	static List<MeetingRow> meetings(AdminReportContent report) {
		return once(report.meetings(), MeetingRow::id);
	}

	/** Every startup once, also one in two of the programs; its counts are the first program's. */
	static List<TeamRow> teams(AdminReportContent report) {
		return once(report.teams(), TeamRow::teamId);
	}

	private static <T> List<T> once(List<T> rows, Function<T, UUID> id) {
		Set<UUID> seen = new HashSet<>();
		return rows.stream().filter(row -> seen.add(id.apply(row))).toList();
	}

	static long held(List<MeetingRow> meetings) {
		return meetings.stream().filter(row -> row.status() == MeetingListStatus.HELD).count();
	}

	/** Every month of the period, the quiet ones too, up to the month the report is made in. */
	static List<Month> months(AdminReportContent report) {
		LocalDate last = report.to().isAfter(report.createdOn()) ? report.createdOn() : report.to();
		List<MeetingRow> meetings = meetings(report);
		List<Month> months = new ArrayList<>();
		for (YearMonth month = YearMonth.from(report.from()); !month.isAfter(YearMonth.from(last)); month = month
				.plusMonths(1)) {
			YearMonth current = month;
			months.add(new Month(current,
					(int) report.requests().stream().filter(row -> YearMonth.from(row.createdOn()).equals(current))
							.count(),
					(int) held(meetings.stream()
							.filter(row -> YearMonth.from(row.startsAt()).equals(current)).toList())));
		}
		return months;
	}

	/** The startups with the most held meetings, then the most time; those without one are left out. */
	static List<TeamRow> mostActive(AdminReportContent report, int limit) {
		return report.teams().stream()
				.filter(row -> row.held() > 0)
				.sorted(Comparator.comparingInt(TeamRow::held).thenComparingInt(TeamRow::minutes).reversed()
						.thenComparing(TeamRow::team))
				.limit(limit)
				.toList();
	}

	/** How many rows have each value, most first, with the rows that have none last under {@code missing}. */
	static <T> List<Count> counts(List<T> rows, Function<T, @Nullable String> value, String missing) {
		Map<String, Integer> counts = new LinkedHashMap<>();
		int without = 0;
		for (T row : rows) {
			String label = value.apply(row);
			if (label == null) {
				without++;
			} else {
				counts.merge(label, 1, Integer::sum);
			}
		}
		List<Count> result = new ArrayList<>(counts.entrySet().stream()
				.map(entry -> new Count(entry.getKey(), entry.getValue()))
				.sorted(Comparator.comparingInt(Count::count).reversed().thenComparing(Count::label))
				.toList());
		if (without > 0) {
			result.add(new Count(missing, without));
		}
		return result;
	}

	/** The mean to one decimal of the rows that have a value, and how many those are; null when none has. */
	static @Nullable Average average(List<@Nullable Double> values) {
		List<Double> known = values.stream().filter(Objects::nonNull).toList();
		return known.isEmpty()
				? null
				: new Average(Math.round(known.stream().mapToDouble(Double::doubleValue).average().orElse(0) * 10)
						/ 10.0, known.size());
	}

	record Average(double value, int rows) {
	}

	static int percent(long part, long total) {
		return total == 0 ? 0 : (int) Math.round(100.0 * part / total);
	}
}
