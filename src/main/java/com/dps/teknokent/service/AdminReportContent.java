package com.dps.teknokent.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestStatus;

/**
 * What an official program report says, gathered once and written out as both the PDF and the Excel file. It holds
 * names of teams, team leads and mentors, and no e-mail address or phone number. With {@code scores} off it has no
 * per-mentor averages, and with {@code comments} off no comments.
 * <p>
 * A startup in two of the programs has a row in each, as does a meeting of its that names no program, so totals over
 * the
 * programs go by the rows' ids ({@link AdminReportFigures#meetings}, {@link AdminReportFigures#teams}). {@code actions}
 * and {@code progressUpdates} are such totals already.
 */
record AdminReportContent(
		LocalDate from,
		LocalDate to,
		LocalDate createdOn,
		@Nullable String note,
		boolean scores,
		boolean comments,
		List<ProgramPart> programs,
		List<TeamRow> teams,
		List<RequestRow> requests,
		List<TopicRow> topics,
		List<TopicRow> labels,
		List<MeetingRow> meetings,
		List<MentorRow> mentors,
		Ratings ratings,
		List<Comment> commentRows,
		List<HomeworkRow> homework,
		Actions actions,
		long progressUpdates) {

	/**
	 * One program's numbers for the period. {@code mentors} have accepted a place in the program, and {@code
	 * activeMentors} are those of them who held a meeting. {@code stages} counts teams per maturity, then those
	 * without one.
	 */
	record ProgramPart(
			String name,
			@Nullable LocalDate start,
			@Nullable LocalDate end,
			int teams,
			int requests,
			int meetings,
			int held,
			int feedback,
			int mentors,
			int activeMentors,
			List<Integer> stages,
			Attendance attendance,
			Actions actions,
			long progressUpdates) {
	}

	/** {@code averageRate} is 0–100 over the sessions that had participants; null when none did. */
	record Attendance(boolean enabled, int sessions, int participants, @Nullable Integer averageRate) {
	}

	/** Action items made in the period, homework copies left out; {@code overdue} is the open ones past their date. */
	record Actions(int created, int completed, int open, int overdue) {
	}

	/** A startup in the program today, with its requests, held meetings and their minutes in the period. */
	record TeamRow(UUID teamId, String program, String team, @Nullable String leader, @Nullable String maturity,
			@Nullable String sector, @Nullable String fundingStage, int requests, int held, int minutes) {
	}

	/**
	 * {@code acceptDays}: days until the mentor accepted. {@code meetingDays}: days until the team's first held meeting
	 * with that mentor. Null when it has not happened.
	 */
	record RequestRow(UUID teamId, String program, String team, String mentor, String topic,
			MentorshipRequestStatus status,
			LocalDate createdOn, boolean outcomeWritten, @Nullable Double acceptDays, @Nullable Double meetingDays) {
	}

	record Count(String label, int count) {
	}

	/**
	 * Mentoring on one topic: a support area startups chose on their requests, or a label coordinators gave mentors.
	 * Requests made in the period, meetings held in it (a group session once per mentor for the minutes), the startups
	 * that asked or met, the mentors who met, and the startups' average score on those meetings: null without one, or
	 * when the report leaves scores out. A null label gathers the meetings no request names a support area for.
	 */
	record TopicRow(@Nullable String label, int requests, int accepted, int held, int minutes, int startups,
			int mentors,
			@Nullable Double average, int ratings) {
	}

	/**
	 * {@code expertise}: the mentor's own areas of expertise, comma-separated; empty when they gave none. {@code mode}
	 * is the startup's request's; null for a meeting without one.
	 */
	record MeetingRow(UUID id, UUID teamId, @Nullable UUID mentorId, String program, LocalDateTime startsAt,
			String team, @Nullable String mentor, String expertise, int minutes, MeetingListStatus status,
			@Nullable MeetingMode mode,
			@Nullable MeetingCancelCategory cancelReason) {
	}

	/**
	 * A mentor's held meetings in the period, a group session once, and their length in minutes. The average is of
	 * the teams' ratings on those meetings; null when no team rated one, or when the report leaves scores out.
	 */
	record MentorRow(String name, String expertise, int meetings, int minutes, int teams, @Nullable Double average,
			int ratings) {
	}

	/**
	 * The two forms apart: the team's four questions and the mentor's two. Averages are null without answers. {@code
	 * menteeSpread} counts the teams' answers from 1 to 5, and {@code ratedMeetings} the held meetings with a form
	 * from either side.
	 */
	record Ratings(
			int menteeForms,
			int mentorForms,
			List<@Nullable Double> menteeQuestions,
			List<@Nullable Double> mentorQuestions,
			@Nullable Double menteeAverage,
			int menteeAnswers,
			int menteeHigh,
			List<Integer> menteeSpread,
			int heldMeetings,
			int ratedMeetings,
			List<Count> qualities) {
	}

	/**
	 * A free-text note left on a feedback form, with which side wrote it but never who. Only the month: the exact day
	 * next to the meeting list would show whose it is.
	 */
	record Comment(MeetingFeedbackSide side, YearMonth month, String text) {
	}

	record HomeworkRow(String program, String title, @Nullable LocalDate due, int teams, int submitted, int late,
			int overdue, int open, @Nullable Double averageGrade) {
	}
}
