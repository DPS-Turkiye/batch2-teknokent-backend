package com.dps.teknokent.service;

import static com.dps.teknokent.service.AdminReportFigures.held;
import static com.dps.teknokent.service.AdminReportFigures.percent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.StartupMaturity;
import com.dps.teknokent.service.AdminReportContent.Actions;
import com.dps.teknokent.service.AdminReportContent.Comment;
import com.dps.teknokent.service.AdminReportContent.Count;
import com.dps.teknokent.service.AdminReportContent.HomeworkRow;
import com.dps.teknokent.service.AdminReportContent.MeetingRow;
import com.dps.teknokent.service.AdminReportContent.MentorRow;
import com.dps.teknokent.service.AdminReportContent.ProgramPart;
import com.dps.teknokent.service.AdminReportContent.Ratings;
import com.dps.teknokent.service.AdminReportContent.RequestRow;
import com.dps.teknokent.service.AdminReportContent.TeamRow;
import com.dps.teknokent.service.AdminReportContent.TopicRow;
import com.dps.teknokent.util.PdfLayout;
import com.dps.teknokent.util.PdfLayout.Series;
import com.dps.teknokent.util.Texts;

/**
 * Writes an official report as a PDF in Turkish, following the layout of the first report made by hand (9 December
 * 2026): fixed sentences filled with the numbers, a table where the programs differ, and a plain sentence where a
 * section has nothing to show. The general information and the main totals come first, the detail starts on a page of
 * its own, and the full lists close the report.
 */
final class AdminReportPdf {

	static final Locale TURKISH = Locale.forLanguageTag("tr");
	private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", TURKISH);
	private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", TURKISH);
	private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

	private static final int TOP_AREAS = 5;
	private static final int CHART_TOPICS = 10;
	private static final int CHART_MONTHS = 12;
	private static final int TOP_TEAMS = 10;

	private final AdminReportContent report;
	/** Each once, for the totals; the tables per program show {@code report}'s own rows. */
	private final List<TeamRow> teams;
	private final List<MeetingRow> meetings;
	private final PdfLayout pdf;

	private AdminReportPdf(AdminReportContent report) {
		this.report = report;
		this.teams = AdminReportFigures.teams(report);
		this.meetings = AdminReportFigures.meetings(report);
		this.pdf = new PdfLayout(t("adminReport.fileTitle"));
	}

	static byte[] write(AdminReportContent report) {
		AdminReportPdf writer = new AdminReportPdf(report);
		writer.all();
		return writer.pdf.toBytes();
	}

	private void all() {
		pdf.title(t("adminReport.title"), List.of(
				t("adminReport.subtitle"),
				t("adminReport.createdOn", longDate(report.createdOn())),
				t("adminReport.period", longDate(report.from()), longDate(report.to()))));
		about();
		if (report.note() != null) {
			pdf.heading(t("adminReport.note.heading"));
			pdf.plainParagraph(report.note());
		}
		scope();
		overview();
		keyFigures();
		monthly();
		pdf.pageBreak();
		requests();
		meetings();
		mentors();
		topics();
		ratings();
		if (report.comments()) {
			comments();
		}
		attendance();
		homework();
		actions();
		stages();
		next();
		pdf.pageBreak();
		lists();
	}

	private void about() {
		pdf.heading(t("adminReport.about.heading"));
		pdf.paragraph(t("adminReport.about.body"));
		pdf.paragraph(t("adminReport.about.processes"));
		pdf.bullets(list("adminReport.about.items"));
	}

	private void scope() {
		pdf.heading(t("adminReport.scope.heading"));
		pdf.paragraph(t("adminReport.scope.body", report.programs().size(), longDate(report.from()),
				longDate(report.to())));
		pdf.bullets(report.programs().stream()
				.map(part -> t("adminReport.scope.program", PdfLayout.literal(part.name()), programDates(part),
						part.teams(), part.requests(), part.meetings()))
				.toList());
		pdf.paragraph(t("adminReport.scope.source", longDate(report.createdOn())));
	}

	private void overview() {
		pdf.heading(t("adminReport.overview.heading"));
		pdf.paragraph(t("adminReport.overview.body", teams.size(), report.requests().size(), meetings.size(),
				held(meetings), report.ratings().menteeForms() + report.ratings().mentorForms()));
		pdf.table(
				columns("program", "team", "requests", "meetings", "held", "feedback"),
				report.programs().stream()
						.map(part -> List.of(part.name(), n(part.teams()), n(part.requests()), n(part.meetings()),
								n(part.held()), n(part.feedback())))
						.toList(),
				new float[] { 3.2f, 1, 1, 1.4f, 1.4f, 1.3f },
				new boolean[] { false, true, true, true, true, true });
		if (teams.size() < report.teams().size() || meetings.size() < report.meetings().size()) {
			pdf.paragraph(t("adminReport.overview.shared"));
		}
	}

	private void keyFigures() {
		pdf.subheading(t("adminReport.key.heading"));
		pdf.table(columns("figure", "value"), keyRows(report), new float[] { 1.6f, 3 },
				new boolean[] { false, false });
	}

	/** The main totals in short, a name and a value each; every one is explained in its own section. */
	static List<List<String>> keyRows(AdminReportContent report) {
		List<List<String>> rows = new ArrayList<>();
		List<TeamRow> teams = AdminReportFigures.teams(report);
		List<MeetingRow> meetings = AdminReportFigures.meetings(report);
		long asked = teamCount(report.teams().stream().filter(row -> row.requests() > 0), TeamRow::teamId);
		long met = teamCount(report.teams().stream().filter(row -> row.held() > 0), TeamRow::teamId);
		if (!teams.isEmpty()) {
			rows.add(share("asked", asked, teams.size()));
			rows.add(share("met", met, teams.size()));
			rows.add(share("notMet", teams.size() - met, teams.size()));
		}
		long accepted = accepted(report);
		figure(rows, "requests", !report.requests().isEmpty(), report.requests().size(), accepted,
				percent(accepted, report.requests().size()));
		long unconfirmed = meetings.stream()
				.filter(row -> row.status() == MeetingListStatus.UNCONFIRMED).count();
		figure(rows, "meetings", !meetings.isEmpty(), meetings.size(), held(meetings), unconfirmed);
		figure(rows, "mentors", !report.mentors().isEmpty(), report.mentors().size(),
				hours(report.mentors().stream().mapToInt(MentorRow::minutes).sum()));
		report.topics().stream().filter(row -> row.label() != null && row.held() > 0).findFirst()
				.ifPresent(row -> figure(rows, "topic", true, topicLabel(row), row.held()));
		Ratings ratings = report.ratings();
		int forms = ratings.menteeForms() + ratings.mentorForms();
		if (forms > 0 && ratings.menteeAverage() == null) {
			rows.add(List.of(t("adminReport.key.ratings"), t("adminReport.key.ratings.mentorOnly", forms)));
		} else {
			figure(rows, "ratings", forms > 0, forms, decimal(ratings.menteeAverage()));
		}
		for (ProgramPart part : report.programs()) {
			AdminReportContent.Attendance attendance = part.attendance();
			if (attendance.enabled() && attendance.averageRate() != null) {
				rows.add(List.of(t("adminReport.key.attendance", part.name()),
						t("adminReport.key.attendance.value", attendance.sessions(), attendance.averageRate())));
			}
		}
		List<HomeworkRow> homework = report.homework();
		figure(rows, "homework", !homework.isEmpty(), homework.size(),
				homework.stream().mapToInt(HomeworkRow::submitted).sum(),
				homework.stream().mapToInt(HomeworkRow::late).sum(),
				homework.stream().mapToInt(HomeworkRow::overdue).sum());
		Actions actions = report.actions();
		figure(rows, "actions", actions.created() > 0, actions.created(), actions.completed(), actions.overdue());
		return rows;
	}

	private static <T> long teamCount(Stream<T> rows, Function<T, UUID> teamId) {
		return rows.map(teamId).distinct().count();
	}

	private static void figure(List<List<String>> rows, String key, boolean any, Object... values) {
		rows.add(List.of(t("adminReport.key." + key),
				any ? t("adminReport.key." + key + ".value", values) : t("adminReport.key.none")));
	}

	private static List<String> share(String key, long part, long total) {
		return List.of(t("adminReport.key." + key), t("adminReport.key.share", part, total, percent(part, total)));
	}

	static long accepted(AdminReportContent report) {
		return report.requests().stream().filter(row -> row.status() == MentorshipRequestStatus.ACCEPTED).count();
	}

	/** Requests and held meetings per month; only the last months of a long period fit. */
	private void monthly() {
		if (report.requests().isEmpty() && report.meetings().isEmpty()) {
			return;
		}
		List<AdminReportFigures.Month> all = AdminReportFigures.months(report);
		List<AdminReportFigures.Month> months = all.subList(Math.max(0, all.size() - CHART_MONTHS), all.size());
		pdf.subheading(t("adminReport.months.heading"));
		pdf.barChart(months.stream().map(row -> month(row.month())).toList(),
				List.of(new Series(t("adminReport.column.requests"),
						months.stream().map(AdminReportFigures.Month::requests).toList()),
						new Series(t("adminReport.column.held"),
								months.stream().map(AdminReportFigures.Month::held).toList())),
				all.size() > CHART_MONTHS ? t("adminReport.months.last", CHART_MONTHS) : t("adminReport.months.all"));
	}

	private void requests() {
		pdf.heading(t("adminReport.requests.heading"));
		List<RequestRow> requests = report.requests();
		if (requests.isEmpty()) {
			pdf.paragraph(t("adminReport.requests.none"));
			return;
		}
		long teams = teamCount(requests.stream(), RequestRow::teamId);
		long outcomes = requests.stream().filter(RequestRow::outcomeWritten).count();
		pdf.paragraph(t("adminReport.requests.body", teams, requests.size(), outcomes));
		pdf.paragraph(t("adminReport.requests.statuses"));
		Map<MentorshipRequestStatus, Integer> counts = new EnumMap<>(MentorshipRequestStatus.class);
		requests.forEach(row -> counts.merge(row.status(), 1, Integer::sum));
		pdf.bullets(counts.entrySet().stream()
				.sorted(Map.Entry.<MentorshipRequestStatus, Integer>comparingByValue().reversed())
				.map(entry -> countShare(t("adminReport.requestStatus." + entry.getKey()), entry.getValue(),
						requests.size()))
				.toList());
		speed(requests);
		List<String> asked = report.topics().stream()
				.filter(row -> row.label() != null && row.requests() > 0)
				.sorted(Comparator.comparingInt(TopicRow::requests).reversed())
				.limit(TOP_AREAS)
				.map(row -> PdfLayout.literal(row.label()) + " (" + row.requests() + ")")
				.toList();
		if (!asked.isEmpty()) {
			pdf.paragraph(t("adminReport.requests.topics", String.join(", ", asked)));
		}
	}

	/** How many requests mentors accepted, and how long that and the first meeting took. */
	private void speed(List<RequestRow> requests) {
		List<String> items = new ArrayList<>();
		long accepted = accepted(report);
		items.add(t("adminReport.speed.accepted", percent(accepted, requests.size()), accepted, requests.size()));
		AdminReportFigures.Average accept = AdminReportFigures
				.average(requests.stream().map(RequestRow::acceptDays).toList());
		if (accept != null) {
			items.add(t("adminReport.speed.accept", decimal(accept.value()), accept.rows()));
		}
		AdminReportFigures.Average meeting = AdminReportFigures
				.average(requests.stream().map(RequestRow::meetingDays).toList());
		if (meeting != null) {
			items.add(t("adminReport.speed.meeting", decimal(meeting.value()), meeting.rows()));
		}
		pdf.paragraph(t("adminReport.speed.heading"));
		pdf.bullets(items);
	}

	private void meetings() {
		pdf.heading(t("adminReport.meetings.heading"));
		if (meetings.isEmpty()) {
			pdf.paragraph(t("adminReport.meetings.none"));
			return;
		}
		long teamCount = teamCount(meetings.stream(), MeetingRow::teamId);
		long mentors = meetings.stream().map(MeetingRow::mentorId).filter(Objects::nonNull).distinct().count();
		long minutes = Math.round(meetings.stream().mapToInt(MeetingRow::minutes).average().orElse(0));
		pdf.paragraph(t("adminReport.meetings.body", meetings.size(), teamCount, mentors, minutes));
		pdf.paragraph(t("adminReport.meetings.statuses"));
		Map<MeetingListStatus, Integer> counts = new EnumMap<>(MeetingListStatus.class);
		meetings.forEach(row -> counts.merge(row.status(), 1, Integer::sum));
		List<String> lines = new ArrayList<>();
		for (MeetingListStatus status : List.of(MeetingListStatus.HELD, MeetingListStatus.UNCONFIRMED,
				MeetingListStatus.PLANNED, MeetingListStatus.CANCELLED, MeetingListStatus.NO_SHOW)) {
			if (counts.containsKey(status)) {
				lines.add(countShare(t("adminReport.meetingStatus." + status), counts.getOrDefault(status, 0),
						meetings.size()));
			}
		}
		pdf.bullets(lines);
		int unconfirmed = counts.getOrDefault(MeetingListStatus.UNCONFIRMED, 0);
		if (unconfirmed > 0) {
			pdf.paragraph(t("adminReport.meetings.unconfirmed", unconfirmed));
		}
		pdf.paragraph(t("adminReport.meetings.modes", inline(AdminReportFigures.counts(meetings,
				AdminReportPdf::modeLabel, t("adminReport.column.unspecified").toLowerCase(TURKISH)))));
		List<MeetingRow> cancelled = meetings.stream()
				.filter(row -> row.status() == MeetingListStatus.CANCELLED).toList();
		if (!cancelled.isEmpty()) {
			pdf.paragraph(t("adminReport.meetings.cancelReasons", inline(AdminReportFigures.counts(cancelled,
					AdminReportPdf::cancelLabel, t("adminReport.column.unspecified").toLowerCase(TURKISH)))));
		}
		mostActive();
	}

	private void mostActive() {
		List<TeamRow> active = AdminReportFigures.mostActive(report, TOP_TEAMS);
		if (active.isEmpty()) {
			return;
		}
		pdf.subheading(t("adminReport.active.heading", active.size()));
		pdf.table(columns("team", "program", "requests", "held", "hours"),
				active.stream().map(row -> List.of(row.team(), row.program(), n(row.requests()), n(row.held()),
						hours(row.minutes()))).toList(),
				new float[] { 2.4f, 2.6f, 0.9f, 1.4f, 0.9f }, new boolean[] { false, false, true, true, true });
	}

	private static String inline(List<Count> counts) {
		return String.join(", ", counts.stream()
				.map(count -> PdfLayout.literal(count.label()) + " (" + count.count() + ")").toList());
	}

	private static String countShare(String label, int count, int total) {
		return t("adminReport.countShare", label, count, percent(count, total));
	}

	static @Nullable String modeLabel(MeetingRow row) {
		return row.mode() == null ? null : t("adminReport.meetingMode." + row.mode());
	}

	static @Nullable String cancelLabel(MeetingRow row) {
		return row.cancelReason() == null ? null : t("adminReport.cancelReason." + row.cancelReason());
	}

	private void mentors() {
		pdf.heading(t("adminReport.mentors.heading"));
		List<MentorRow> mentors = report.mentors();
		if (mentors.isEmpty()) {
			pdf.paragraph(t("adminReport.mentors.none"));
			mentorPool();
			return;
		}
		int minutes = mentors.stream().mapToInt(MentorRow::minutes).sum();
		pdf.paragraph(t("adminReport.mentors.body", mentors.size(), hours(minutes),
				hours(Math.round((float) minutes / mentors.size()))));
		mentorPool();
		List<String> headers = new ArrayList<>(columns("mentor", "expertise", "mentorMeetings", "hours", "teams"));
		if (report.scores()) {
			headers.addAll(columns("average", "ratings"));
		}
		pdf.table(headers,
				mentors.stream().map(row -> {
					List<String> cells = new ArrayList<>(
							List.of(row.name(), row.expertise(), n(row.meetings()), hours(row.minutes()),
									n(row.teams())));
					if (report.scores()) {
						cells.add(decimal(row.average()));
						cells.add(n(row.ratings()));
					}
					return cells;
				}).toList(),
				report.scores() ? new float[] { 2.2f, 3, 1.2f, 0.8f, 1.1f, 1.2f, 1 }
						: new float[] { 2.2f, 3, 1.2f, 0.8f, 1.1f },
				new boolean[] { false, false, true, true, true, true, true });
	}

	/** How many of each program's mentors held a meeting. */
	private void mentorPool() {
		pdf.bullets(report.programs().stream()
				.map(part -> part.mentors() == 0
						? t("adminReport.mentors.noPool", PdfLayout.literal(part.name()))
						: t("adminReport.mentors.pool", PdfLayout.literal(part.name()), part.mentors(),
								part.activeMentors(), percent(part.activeMentors(), part.mentors())))
				.toList());
	}

	private void topics() {
		pdf.heading(t("adminReport.topics.heading"));
		pdf.paragraph(t("adminReport.topics.intro"));
		pdf.subheading(t("adminReport.topics.areas"));
		topicPart(report.topics(), "adminReport.topics.areasBody", "adminReport.topics.areasNone",
				"adminReport.column.topicName");
		pdf.subheading(t("adminReport.topics.labels"));
		topicPart(report.labels(), "adminReport.topics.labelsBody", "adminReport.topics.labelsNone",
				"adminReport.column.label");
		if (!report.labels().isEmpty()) {
			pdf.paragraph(t("adminReport.topics.labelsNote"));
		}
	}

	/** One way of grouping by topic: the lead topic in a sentence, a bar chart of the top ones, then every row. */
	private void topicPart(List<TopicRow> rows, String bodyKey, String noneKey, String columnKey) {
		if (rows.isEmpty()) {
			pdf.paragraph(t(noneKey));
			return;
		}
		List<TopicRow> named = rows.stream().filter(row -> row.label() != null).toList();
		TopicRow lead = named.isEmpty() ? null : named.get(0);
		if (lead != null && lead.held() > 0) {
			pdf.paragraph(t(bodyKey, PdfLayout.literal(lead.label()), lead.held(), hours(lead.minutes())));
		}
		List<TopicRow> charted = named.stream().filter(row -> row.held() > 0).limit(CHART_TOPICS).toList();
		if (!charted.isEmpty()) {
			pdf.barChart(charted.stream().map(row -> PdfLayout.literal(row.label())).toList(),
					List.of(new Series("", charted.stream().map(TopicRow::held).toList())),
					t("adminReport.topics.chart", charted.size()));
		}
		List<String> headers = new ArrayList<>(List.of(t(columnKey)));
		headers.addAll(columns("requests", "accepted", "held", "hours", "teams", "mentors"));
		if (report.scores()) {
			headers.add(t("adminReport.column.average"));
		}
		pdf.table(headers,
				rows.stream().map(row -> {
					List<String> cells = new ArrayList<>(List.of(topicLabel(row), n(row.requests()),
							n(row.accepted()), n(row.held()), hours(row.minutes()), n(row.startups()),
							n(row.mentors())));
					if (report.scores()) {
						cells.add(decimal(row.average()));
					}
					return cells;
				}).toList(),
				report.scores() ? new float[] { 3, 1, 1.1f, 1.3f, 1, 1.1f, 1.1f, 1.2f }
						: new float[] { 3, 1, 1.1f, 1.3f, 1, 1.1f, 1.1f },
				new boolean[] { false, true, true, true, true, true, true, true });
	}

	static String topicLabel(TopicRow row) {
		return row.label() == null ? t("adminReport.topics.unspecified") : row.label();
	}

	private void ratings() {
		pdf.heading(t("adminReport.ratings.heading"));
		Ratings ratings = report.ratings();
		if (ratings.menteeForms() + ratings.mentorForms() == 0) {
			pdf.paragraph(t("adminReport.ratings.none"));
			return;
		}
		pdf.paragraph(t("adminReport.ratings.intro"));
		pdf.paragraph(t("adminReport.ratings.body", ratings.menteeForms(), ratings.mentorForms(),
				ratings.menteeForms() + ratings.mentorForms()));
		pdf.paragraph(t("adminReport.ratings.rated", ratings.heldMeetings(), ratings.ratedMeetings(),
				percent(ratings.ratedMeetings(), ratings.heldMeetings())));
		if (ratings.menteeAnswers() > 0) {
			pdf.paragraph(t("adminReport.ratings.mentee", ratings.menteeAnswers(), decimal(ratings.menteeAverage()),
					ratings.menteeHigh()));
			pdf.barChart(List.of(5, 4, 3, 2, 1).stream().map(score -> t("adminReport.ratings.score", score)).toList(),
					List.of(new Series("", ratings.menteeSpread().reversed())), t("adminReport.ratings.spread"));
		}
		pdf.table(List.of(t("adminReport.ratings.menteeForm"), t("adminReport.column.average")),
				questionRows(list("adminReport.ratings.question.mentee"), ratings.menteeQuestions()),
				new float[] { 5, 1.3f }, new boolean[] { false, true });
		pdf.table(List.of(t("adminReport.ratings.mentorForm"), t("adminReport.column.average")),
				questionRows(list("adminReport.ratings.question.mentor"), ratings.mentorQuestions()),
				new float[] { 5, 1.3f }, new boolean[] { false, true });
		if (!ratings.qualities().isEmpty()) {
			pdf.paragraph(t("adminReport.ratings.qualities"));
			pdf.bullets(ratings.qualities().stream().map(count -> PdfLayout.literal(count.label())).toList());
		}
	}

	static List<List<String>> questionRows(List<String> questions, List<@Nullable Double> averages) {
		List<List<String>> rows = new ArrayList<>();
		for (int i = 0; i < questions.size(); i++) {
			rows.add(List.of(questions.get(i), decimal(i < averages.size() ? averages.get(i) : null)));
		}
		return rows;
	}

	private void comments() {
		pdf.heading(t("adminReport.comments.heading"));
		List<Comment> comments = report.commentRows();
		if (comments.isEmpty()) {
			pdf.paragraph(t("adminReport.comments.none"));
			return;
		}
		pdf.paragraph(t("adminReport.comments.body"));
		pdf.bullets(comments.stream()
				.map(comment -> t("adminReport.comments.item", t("adminReport.side." + comment.side()),
						month(comment.month()), PdfLayout.literal(comment.text())))
				.toList());
	}

	private void attendance() {
		pdf.heading(t("adminReport.attendance.heading"));
		pdf.paragraph(t("adminReport.attendance.intro"));
		pdf.bullets(report.programs().stream().map(part -> {
			String name = PdfLayout.literal(part.name());
			AdminReportContent.Attendance attendance = part.attendance();
			if (!attendance.enabled()) {
				return t("adminReport.attendance.off", name);
			}
			if (attendance.sessions() == 0) {
				return t("adminReport.attendance.noSessions", name);
			}
			if (attendance.averageRate() == null) {
				return t("adminReport.attendance.noRate", name, attendance.sessions());
			}
			return t("adminReport.attendance.program", name, attendance.sessions(), attendance.averageRate(),
					attendance.participants());
		}).toList());
	}

	private void homework() {
		pdf.heading(t("adminReport.homework.heading"));
		List<HomeworkRow> homework = report.homework();
		if (homework.isEmpty()) {
			pdf.paragraph(t("adminReport.homework.none"));
			return;
		}
		pdf.paragraph(t("adminReport.homework.body", homework.size()));
		pdf.table(columns("homework", "due", "teams", "submitted", "late", "missed", "pending", "grade"),
				homework.stream()
						.map(row -> List.of(
								report.programs().size() > 1 ? row.title() + " (" + row.program() + ")" : row.title(),
								shortDate(row.due()), n(row.teams()), n(row.submitted()), n(row.late()),
								n(row.overdue()), n(row.open()), decimal(row.averageGrade())))
						.toList(),
				new float[] { 3, 1.3f, 1, 1.1f, 1, 1.1f, 1.1f, 1 },
				new boolean[] { false, false, true, true, true, true, true, true });
	}

	private void actions() {
		pdf.heading(t("adminReport.actions.heading"));
		Actions total = report.actions();
		if (total.created() == 0) {
			pdf.paragraph(t("adminReport.actions.none"));
			return;
		}
		pdf.paragraph(t("adminReport.actions.body", total.created(), total.completed(), total.open(),
				total.overdue()));
		pdf.table(columns("program", "created", "completed", "open", "overdue"),
				report.programs().stream().map(part -> {
					Actions actions = part.actions();
					return List.of(part.name(), n(actions.created()), n(actions.completed()), n(actions.open()),
							n(actions.overdue()));
				}).toList(),
				new float[] { 3.2f, 1.2f, 1.2f, 1, 1.2f },
				new boolean[] { false, true, true, true, true });
	}

	private void stages() {
		pdf.heading(t("adminReport.stages.heading"));
		if (teams.isEmpty()) {
			pdf.paragraph(t("adminReport.stages.none"));
			return;
		}
		StartupMaturity[] maturities = StartupMaturity.values();
		List<String> parts = new ArrayList<>();
		for (int i = 0; i < maturities.length; i++) {
			String label = maturities[i].value();
			long count = teams.stream().filter(team -> label.equals(team.maturity())).count();
			if (count > 0) {
				// "MVP" stays as it is; "Fikir" reads "fikir" inside a sentence.
				parts.add(t("adminReport.stages.item", count,
						label.equals(label.toUpperCase(TURKISH)) ? label : label.toLowerCase(TURKISH)));
			}
		}
		long unspecified = teams.stream().filter(team -> team.maturity() == null).count();
		if (!parts.isEmpty()) {
			pdf.paragraph(t("adminReport.stages.body", joined(parts)));
		}
		if (unspecified > 0) {
			pdf.paragraph(t("adminReport.stages.unspecified", unspecified));
		}
		List<String> headers = new ArrayList<>(List.of(t("adminReport.column.program")));
		Arrays.stream(maturities).map(StartupMaturity::value).forEach(headers::add);
		headers.add(t("adminReport.column.unspecified"));
		pdf.table(headers,
				report.programs().stream().map(part -> {
					List<String> cells = new ArrayList<>(List.of(part.name()));
					part.stages().forEach(count -> cells.add(n(count)));
					return cells;
				}).toList(),
				new float[] { 3, 1, 1.1f, 1, 1, 1.1f, 1.5f },
				new boolean[] { false, true, true, true, true, true, true });
		profile("adminReport.stages.sectors", TeamRow::sector);
		profile("adminReport.stages.funding", TeamRow::fundingStage);
		long progress = report.progressUpdates();
		pdf.paragraph(progress == 0 ? t("adminReport.stages.noProgress") : t("adminReport.stages.progress", progress));
	}

	private void profile(String headingKey, Function<TeamRow, @Nullable String> value) {
		List<Count> counts = AdminReportFigures.counts(teams, value, t("adminReport.column.unspecified"));
		pdf.subheading(t(headingKey));
		pdf.barChart(counts.stream().map(Count::label).toList(),
				List.of(new Series("", counts.stream().map(Count::count).toList())), t("adminReport.stages.chart"));
	}

	private void next() {
		pdf.heading(t("adminReport.next.heading"));
		pdf.paragraph(t("adminReport.next.body"));
		List<String> items = new ArrayList<>();
		if (report.meetings().stream().anyMatch(row -> row.status() == MeetingListStatus.UNCONFIRMED)) {
			items.add(t("adminReport.next.confirm"));
		}
		items.add(t("adminReport.next.outcomes"));
		Ratings ratings = report.ratings();
		if (ratings.menteeForms() + ratings.mentorForms() < 2 * held(meetings)) {
			items.add(t("adminReport.next.feedback"));
		}
		if (report.progressUpdates() == 0) {
			items.add(t("adminReport.next.progress"));
		}
		pdf.bullets(items);
		pdf.paragraph(t("adminReport.next.excel"));
	}

	/** The full lists, each split by program: startups with their leaders, then every request and every meeting. */
	private void lists() {
		pdf.heading(t("adminReport.list.teams"));
		listByProgram(report.teams(), TeamRow::program, columns("team", "leader", "maturity"),
				row -> List.of(row.team(), blank(row.leader()), blank(row.maturity())),
				new float[] { 2.4f, 2.4f, 1.4f }, "adminReport.stages.none");
		pdf.heading(t("adminReport.list.requests"));
		listByProgram(report.requests(), RequestRow::program,
				columns("team", "mentor", "topic", "requestDate", "status"),
				row -> List.of(row.team(), row.mentor(), row.topic(), shortDate(row.createdOn()),
						t("adminReport.requestStatus." + row.status())),
				new float[] { 2, 2, 1.9f, 1.3f, 2.1f }, "adminReport.requests.none");
		pdf.heading(t("adminReport.list.meetings"));
		listByProgram(report.meetings(), MeetingRow::program,
				columns("team", "mentor", "meetingDate", "minutes", "status"),
				row -> List.of(row.team(), blank(row.mentor()), DATE_TIME.format(row.startsAt()), n(row.minutes()),
						t("adminReport.meetingStatus." + row.status())),
				new float[] { 2, 2, 1.6f, 0.9f, 1.5f }, "adminReport.meetings.none");
	}

	private <T> void listByProgram(List<T> rows, Function<T, String> program, List<String> headers,
			Function<T, List<String>> cells, float[] weights, String noneKey) {
		if (rows.isEmpty()) {
			pdf.paragraph(t(noneKey));
			return;
		}
		Map<String, List<T>> byProgram = rows.stream()
				.collect(Collectors.groupingBy(program, LinkedHashMap::new, Collectors.toList()));
		byProgram.forEach((name, own) -> {
			pdf.subheading(t("adminReport.list.program", name, own.size()));
			pdf.table(headers, own.stream().map(cells).toList(), weights, new boolean[weights.length]);
		});
	}

	private static String blank(@Nullable String value) {
		return value == null ? "" : value;
	}

	private static String programDates(ProgramPart part) {
		if (part.start() == null) {
			return part.end() == null ? t("adminReport.noDate") : t("adminReport.endsOn", longDate(part.end()));
		}
		return part.end() == null
				? t("adminReport.startsOn", longDate(part.start()))
				: longDate(part.start()) + " – " + longDate(part.end());
	}

	/** "a", "a ve b", "a, b ve c". */
	private static String joined(List<String> parts) {
		if (parts.size() == 1) {
			return parts.get(0);
		}
		return t("adminReport.stages.and", String.join(", ", parts.subList(0, parts.size() - 1)),
				parts.get(parts.size() - 1));
	}

	static List<String> columns(String... keys) {
		return Arrays.stream(keys).map(key -> t("adminReport.column." + key)).toList();
	}

	static List<String> list(String key) {
		return List.of(t(key).split("\\|"));
	}

	static String t(String key, Object... args) {
		return Texts.get(AppLanguage.TR, key, args);
	}

	static String longDate(LocalDate date) {
		return LONG_DATE.format(date);
	}

	static String month(YearMonth month) {
		return MONTH.format(month);
	}

	static String shortDate(@Nullable LocalDate date) {
		return date == null ? "" : SHORT_DATE.format(date);
	}

	static String n(long value) {
		return Long.toString(value);
	}

	/** One decimal with a comma, as Turkish writes it; a dash when there is nothing to average. */
	static String decimal(@Nullable Double value) {
		return value == null ? t("adminReport.ratings.noAnswer") : String.format(TURKISH, "%.1f", value);
	}

	/** Hours to two decimals at most, with a comma: 45 minutes are "0,75", 120 are "2". */
	static String hours(int minutes) {
		return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP)
				.stripTrailingZeros().toPlainString().replace('.', ',');
	}
}
