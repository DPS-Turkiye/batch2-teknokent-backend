package com.dps.teknokent.service;

import static com.dps.teknokent.service.AdminReportPdf.DATE_TIME;
import static com.dps.teknokent.service.AdminReportPdf.columns;
import static com.dps.teknokent.service.AdminReportPdf.list;
import static com.dps.teknokent.service.AdminReportPdf.longDate;
import static com.dps.teknokent.service.AdminReportPdf.month;
import static com.dps.teknokent.service.AdminReportPdf.shortDate;
import static com.dps.teknokent.service.AdminReportPdf.t;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.StartupMaturity;
import com.dps.teknokent.service.AdminReportContent.ProgramPart;
import com.dps.teknokent.util.TableExport;
import com.dps.teknokent.util.TableExport.Sheet;

/**
 * Writes an official report's full lists as an Excel workbook, one sheet each: the summary, programs, startups,
 * requests, meetings, mentors, scores, homework and, when the report has them, comments. Counts stay numbers so they
 * can be summed; an empty value is an empty cell.
 */
final class AdminReportWorkbook {

	private AdminReportWorkbook() {
	}

	static byte[] write(AdminReportContent report) {
		List<Sheet> sheets = new ArrayList<>();
		sheets.add(summary(report));
		sheets.add(programs(report));
		sheets.add(new Sheet(t("adminReport.sheet.teams"),
				columns("program", "team", "leader", "maturity", "sector", "funding", "requests", "held", "hours"),
				report.teams().stream()
						.map(row -> cells(row.program(), row.team(), row.leader(), row.maturity(), row.sector(),
								row.fundingStage(), row.requests(), row.held(), hours(row.minutes())))
						.toList()));
		sheets.add(new Sheet(t("adminReport.sheet.requests"),
				columns("program", "team", "mentor", "topic", "status", "requestDate", "outcome", "acceptDays",
						"meetingDays"),
				report.requests().stream()
						.map(row -> cells(row.program(), row.team(), row.mentor(), row.topic(),
								t("adminReport.requestStatus." + row.status()), shortDate(row.createdOn()),
								t(row.outcomeWritten() ? "adminReport.yes" : "adminReport.no"), row.acceptDays(),
								row.meetingDays()))
						.toList()));
		sheets.add(new Sheet(t("adminReport.sheet.meetings"),
				columns("program", "meetingDate", "team", "mentor", "expertise", "minutes", "status", "mode",
						"cancelReason"),
				report.meetings().stream()
						.map(row -> cells(row.program(), DATE_TIME.format(row.startsAt()), row.team(), row.mentor(),
								row.expertise(), row.minutes(), t("adminReport.meetingStatus." + row.status()),
								AdminReportPdf.modeLabel(row), AdminReportPdf.cancelLabel(row)))
						.toList()));
		List<String> mentorHeaders = new ArrayList<>(
				columns("mentor", "expertise", "mentorMeetings", "hours", "teams"));
		if (report.scores()) {
			mentorHeaders.addAll(columns("average", "ratings"));
		}
		sheets.add(new Sheet(t("adminReport.sheet.mentors"), mentorHeaders,
				report.mentors().stream().map(row -> {
					List<Object> cells = cells(row.name(), row.expertise(), row.meetings(), hours(row.minutes()),
							row.teams());
					if (report.scores()) {
						cells.add(blankIfNull(row.average()));
						cells.add(row.ratings());
					}
					return cells;
				}).toList()));
		sheets.add(topics(t("adminReport.sheet.topics"), "adminReport.column.topicName", report.topics(), report));
		sheets.add(topics(t("adminReport.sheet.labels"), "adminReport.column.label", report.labels(), report));
		sheets.add(new Sheet(t("adminReport.sheet.months"), columns("month", "requests", "held"),
				AdminReportFigures.months(report).stream()
						.map(row -> cells(month(row.month()), row.requests(), row.held()))
						.toList()));
		sheets.add(ratings(report));
		sheets.add(new Sheet(t("adminReport.sheet.homework"),
				columns("program", "homework", "due", "teams", "submitted", "late", "missed", "pending", "grade"),
				report.homework().stream()
						.map(row -> cells(row.program(), row.title(), shortDate(row.due()), row.teams(),
								row.submitted(), row.late(), row.overdue(), row.open(),
								blankIfNull(row.averageGrade())))
						.toList()));
		if (report.comments()) {
			sheets.add(new Sheet(t("adminReport.sheet.comments"), columns("side", "month", "comment"),
					report.commentRows().stream()
							.map(row -> cells(t("adminReport.side." + row.side()), month(row.month()), row.text()))
							.toList()));
		}
		return TableExport.xlsx(sheets);
	}

	private static Sheet summary(AdminReportContent report) {
		List<List<Object>> rows = new ArrayList<>();
		rows.add(cells(t("adminReport.summary.period"),
				longDate(report.from()) + " – " + longDate(report.to())));
		rows.add(cells(t("adminReport.summary.createdOn"), longDate(report.createdOn())));
		rows.add(cells(t("adminReport.summary.programs"),
				String.join(", ", report.programs().stream().map(ProgramPart::name).toList())));
		if (report.note() != null) {
			rows.add(cells(t("adminReport.summary.note"), report.note()));
		}
		AdminReportPdf.keyRows(report).forEach(row -> rows.add(new ArrayList<>(row)));
		return new Sheet(t("adminReport.sheet.summary"), columns("item", "value"), rows);
	}

	private static Sheet programs(AdminReportContent report) {
		List<String> headers = new ArrayList<>(columns("program", "team", "requests", "meetings", "held", "feedback",
				"mentorPool", "activeMentors", "sessions", "participants", "attendanceRate", "created", "completed",
				"open", "overdue", "progress"));
		for (StartupMaturity maturity : StartupMaturity.values()) {
			headers.add(maturity.value());
		}
		headers.add(t("adminReport.column.unspecified"));
		List<List<Object>> rows = new ArrayList<>();
		for (ProgramPart part : report.programs()) {
			List<Object> row = cells(part.name(), part.teams(), part.requests(), part.meetings(), part.held(),
					part.feedback(), part.mentors(), part.activeMentors(), part.attendance().sessions(),
					part.attendance().participants(),
					blankIfNull(part.attendance().averageRate()), part.actions().created(),
					part.actions().completed(), part.actions().open(), part.actions().overdue(),
					part.progressUpdates());
			row.addAll(part.stages());
			rows.add(row);
		}
		return new Sheet(t("adminReport.sheet.programs"), headers, rows);
	}

	private static Sheet topics(String name, String columnKey, List<AdminReportContent.TopicRow> rows,
			AdminReportContent report) {
		List<String> headers = new ArrayList<>(List.of(t(columnKey)));
		headers.addAll(columns("requests", "accepted", "held", "hours", "teams", "mentors"));
		if (report.scores()) {
			headers.addAll(columns("average", "ratings"));
		}
		return new Sheet(name, headers, rows.stream().map(row -> {
			List<Object> cells = cells(AdminReportPdf.topicLabel(row), row.requests(), row.accepted(), row.held(),
					hours(row.minutes()), row.startups(), row.mentors());
			if (report.scores()) {
				cells.add(blankIfNull(row.average()));
				cells.add(row.ratings());
			}
			return cells;
		}).toList());
	}

	private static Sheet ratings(AdminReportContent report) {
		List<List<Object>> rows = new ArrayList<>();
		List<String> mentee = list("adminReport.ratings.question.mentee");
		for (int i = 0; i < mentee.size(); i++) {
			rows.add(cells(t("adminReport.ratings.menteeForm"), mentee.get(i),
					blankIfNull(report.ratings().menteeQuestions().get(i))));
		}
		List<String> mentor = list("adminReport.ratings.question.mentor");
		for (int i = 0; i < mentor.size(); i++) {
			rows.add(cells(t("adminReport.ratings.mentorForm"), mentor.get(i),
					blankIfNull(report.ratings().mentorQuestions().get(i))));
		}
		for (int score = 1; score <= report.ratings().menteeSpread().size(); score++) {
			rows.add(cells(t("adminReport.ratings.menteeForm"), t("adminReport.ratings.scoreCount", score), "",
					report.ratings().menteeSpread().get(score - 1)));
		}
		return new Sheet(t("adminReport.sheet.ratings"),
				List.of(t("adminReport.column.form"), t("adminReport.column.question"),
						t("adminReport.column.average"), t("adminReport.column.answers")),
				rows);
	}

	private static List<Object> cells(@Nullable Object... values) {
		List<Object> cells = new ArrayList<>();
		for (Object value : values) {
			cells.add(blankIfNull(value));
		}
		return cells;
	}

	private static Object blankIfNull(@Nullable Object value) {
		return value == null ? "" : value;
	}

	private static BigDecimal hours(int minutes) {
		return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP).stripTrailingZeros();
	}
}
