package com.dps.teknokent.service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.service.AdminReportContent.Actions;
import com.dps.teknokent.service.AdminReportContent.Attendance;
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

/** Report contents with invented programs, teams and people, for the PDF and Excel tests. */
final class AdminReportSamples {

	static final String ATLAS = "Atlas Girişim Programı '26";
	static final String KUZEY = "Kuzey Hızlandırma 2026";

	/** Zeynep Ersoy gave none. */
	private static final Map<String, String> EXPERTISE = Map.of(
			"Oğuz Kılıç", "Finansman, Yatırım Süreçleri",
			"Hakan Toprak", "İş Geliştirme, Satış",
			"Leyla Şimşek", "Pazarlama");

	private AdminReportSamples() {
	}

	/** Two programs with something in every section. */
	static AdminReportContent full(boolean scores, boolean comments) {
		List<TeamRow> teams = List.of(
				team(ATLAS, "Mavi Kanat Robotik", "Deniz Arslan", "Prototip", "Donanım", "Pre-seed", 2, 2, 90),
				team(ATLAS, "PatiBakım", "Ece Yıldırım", "Fikir", "E-ticaret", null, 1, 0, 0),
				team(ATLAS, "Tarla Sensör", "Mert Kaplan", "MVP", "Donanım", "Seed", 2, 1, 60),
				team(ATLAS, "Yeşil Döngü", "Selin Acar", null, null, null, 0, 0, 0),
				team(KUZEY, "Kodlama Atölyesi", "Burak Demirtaş", "Gelir", "EdTech", "Kendi kaynaklarıyla", 1, 1,
						60),
				team(KUZEY, "Sağlık Rotası", "İpek Güneş", "MVP", "HealthTech", null, 1, 0, 0),
				team(KUZEY, "Lojistik Ağı", "Can Özkan", "Büyüme", "SaaS", "Pre-seed", 1, 1, 45));
		List<RequestRow> requests = List.of(
				request(ATLAS, "Mavi Kanat Robotik", "Hakan Toprak", "İş Geliştirme", MentorshipRequestStatus.ACCEPTED,
						"2026-10-06", true),
				request(ATLAS, "Mavi Kanat Robotik", "Zeynep Ersoy", "Ürün Tasarımı", MentorshipRequestStatus.ACCEPTED,
						"2026-10-09", true),
				request(ATLAS, "PatiBakım", "Hakan Toprak", "İş Geliştirme", MentorshipRequestStatus.PENDING,
						"2026-10-14", false),
				request(ATLAS, "Tarla Sensör", "Oğuz Kılıç", "Finansman", MentorshipRequestStatus.ACCEPTED,
						"2026-10-20", true),
				request(ATLAS, "Tarla Sensör", "Zeynep Ersoy", "Ürün Tasarımı",
						MentorshipRequestStatus.MORE_INFO_REQUESTED, "2026-11-02", false),
				request(KUZEY, "Kodlama Atölyesi", "Oğuz Kılıç", "Finansman", MentorshipRequestStatus.ACCEPTED,
						"2026-11-04", true),
				request(KUZEY, "Sağlık Rotası", "Hakan Toprak", "İş Geliştirme", MentorshipRequestStatus.WITHDRAWN,
						"2026-11-10", false),
				request(KUZEY, "Lojistik Ağı", "Leyla Şimşek", "Pazarlama", MentorshipRequestStatus.ACCEPTED,
						"2026-11-12", true));
		List<MeetingRow> meetings = List.of(
				meeting(ATLAS, "2026-10-13T10:00", "Mavi Kanat Robotik", "Hakan Toprak", 45, MeetingListStatus.HELD),
				meeting(ATLAS, "2026-10-16T14:00", "Mavi Kanat Robotik", "Zeynep Ersoy", 45, MeetingListStatus.HELD),
				meeting(ATLAS, "2026-10-27T11:00", "Tarla Sensör", "Oğuz Kılıç", 60, MeetingListStatus.HELD),
				meeting(ATLAS, "2026-11-10T10:00", "Mavi Kanat Robotik", "Hakan Toprak", 45,
						MeetingListStatus.UNCONFIRMED),
				meeting(ATLAS, "2026-11-24T15:00", "Tarla Sensör", "Oğuz Kılıç", 30, MeetingListStatus.CANCELLED),
				meeting(ATLAS, "2026-12-29T10:00", "Mavi Kanat Robotik", "Zeynep Ersoy", 45,
						MeetingListStatus.PLANNED),
				meeting(KUZEY, "2026-11-11T09:30", "Kodlama Atölyesi", "Oğuz Kılıç", 60, MeetingListStatus.HELD),
				meeting(KUZEY, "2026-11-18T13:00", "Lojistik Ağı", "Leyla Şimşek", 45, MeetingListStatus.HELD),
				meeting(KUZEY, "2026-12-02T13:00", "Lojistik Ağı", "Leyla Şimşek", 45, MeetingListStatus.NO_SHOW));
		List<MentorRow> mentors = List.of(
				new MentorRow("Oğuz Kılıç", EXPERTISE.getOrDefault("Oğuz Kılıç", ""), 2, 120, 2, scores ? 4.6 : null,
						scores ? 8 : 0),
				new MentorRow("Hakan Toprak", EXPERTISE.getOrDefault("Hakan Toprak", ""), 1, 45, 1, scores ? 4.3 : null,
						scores ? 4 : 0),
				new MentorRow("Leyla Şimşek", EXPERTISE.getOrDefault("Leyla Şimşek", ""), 1, 45, 1, scores ? 3.8 : null,
						scores ? 4 : 0),
				new MentorRow("Zeynep Ersoy", EXPERTISE.getOrDefault("Zeynep Ersoy", ""), 1, 45, 1, null, 0));
		Ratings ratings = new Ratings(4, 3, Arrays.asList(4.5, 4.3, 4.8, 4.0), Arrays.asList(4.0, 3.7), 4.4, 16, 14,
				List.of(0, 0, 2, 6, 8), 5, 4,
				List.of(new Count("Somut aksiyonlar belirlemek", 4), new Count("Yeni bir bakış açısı kazanmak", 3),
						new Count("Hazırlıklı", 2), new Count("Geri bildirime açık", 2),
						new Count("Önceliklerimi netleştirmek", 1)));
		List<Comment> commentRows = comments
				? List.of(
						new Comment(MeetingFeedbackSide.MENTEE, YearMonth.parse("2026-10"),
								"Fiyatlandırma modelimizi baştan düşünmemize yardımcı oldu; bir sonraki görüşmede "
										+ "müşteri görüşmelerinin sonuçlarını konuşacağız."),
						new Comment(MeetingFeedbackSide.MENTOR, YearMonth.parse("2026-10"),
								"Ekip hazırlıklı geldi,\nsorular netti."),
						new Comment(MeetingFeedbackSide.MENTEE, YearMonth.parse("2026-11"),
								"Pazarlama kanalları için somut bir liste çıkardık."))
				: List.of();
		List<HomeworkRow> homework = List.of(
				new HomeworkRow(ATLAS, "Değer önerisi kanvası", LocalDate.parse("2026-10-24"), 4, 2, 1, 1, 0, 82.5),
				new HomeworkRow(ATLAS, "Müşteri görüşmesi özeti", LocalDate.parse("2026-11-21"), 4, 1, 0, 2, 1, null),
				new HomeworkRow(KUZEY, "Finansal model taslağı", LocalDate.parse("2026-12-05"), 3, 3, 0, 0, 0, 74.0));
		List<ProgramPart> parts = List.of(
				new ProgramPart(ATLAS, LocalDate.parse("2026-10-01"), LocalDate.parse("2027-01-15"), 4, 5, 6, 3, 5, 6,
						3,
						List.of(1, 1, 1, 0, 0, 1), new Attendance(true, 8, 14, 76), new Actions(12, 7, 5, 2), 0),
				new ProgramPart(KUZEY, LocalDate.parse("2026-11-01"), null, 3, 3, 3, 2, 2, 0, 0,
						List.of(0, 0, 1, 1, 1, 0), new Attendance(false, 0, 0, null), new Actions(4, 4, 0, 0), 0));
		return new AdminReportContent(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-12-22"),
				LocalDate.parse("2026-12-22"),
				"Bu rapor, 2026 güz dönemi yönetim toplantısı için hazırlanmıştır.\nSayılar 22 Aralık itibarıyladır.",
				scores, comments, parts, teams, requests,
				List.of(topic("Finansman", 2, 2, 2, 120, 2, 1, 4.6, 8, scores),
						topic("İş Geliştirme", 3, 1, 1, 45, 3, 1, 4.3, 4, scores),
						topic("Pazarlama", 1, 1, 1, 45, 1, 1, 3.8, 4, scores),
						topic("Ürün Tasarımı", 2, 1, 1, 45, 2, 1, null, 0, scores)),
				List.of(topic("Büyüme", 4, 3, 3, 165, 3, 2, 4.5, 12, scores),
						topic("Yatırım", 2, 2, 2, 120, 2, 1, 4.6, 8, scores),
						topic("Tasarım", 2, 1, 1, 45, 2, 1, null, 0, scores)),
				meetings, mentors, ratings, commentRows, homework, new Actions(16, 11, 5, 2), 0);
	}

	/** {@link #full} over a period that starts on another day. */
	static AdminReportContent from(LocalDate start) {
		AdminReportContent full = full(true, true);
		return new AdminReportContent(start, full.to(), full.createdOn(), full.note(), true, true, full.programs(),
				full.teams(), full.requests(), full.topics(), full.labels(), full.meetings(), full.mentors(),
				full.ratings(), full.commentRows(), full.homework(), full.actions(), full.progressUpdates());
	}

	/** {@link #full} with a team of the first program, and its first meeting, counted in the second one too. */
	static AdminReportContent shared() {
		AdminReportContent full = full(true, true);
		List<TeamRow> teams = new ArrayList<>(full.teams());
		teams.add(team(KUZEY, "Mavi Kanat Robotik", "Deniz Arslan", "Prototip", "Donanım", "Pre-seed", 0, 1, 45));
		List<MeetingRow> meetings = new ArrayList<>(full.meetings());
		MeetingRow first = full.meetings().get(0);
		meetings.add(new MeetingRow(first.id(), first.teamId(), first.mentorId(), KUZEY, first.startsAt(), first.team(),
				first.mentor(), first.expertise(), first.minutes(), first.status(), first.mode(),
				first.cancelReason()));
		return new AdminReportContent(full.from(), full.to(), full.createdOn(), full.note(), true, true,
				full.programs(), teams, full.requests(), full.topics(), full.labels(), meetings, full.mentors(),
				full.ratings(), full.commentRows(), full.homework(), full.actions(), full.progressUpdates());
	}

	/** One program with no activity at all in the period. */
	static AdminReportContent empty() {
		ProgramPart part = new ProgramPart(KUZEY, null, null, 0, 0, 0, 0, 0, 0, 0, List.of(0, 0, 0, 0, 0, 0),
				new Attendance(true, 0, 0, null), new Actions(0, 0, 0, 0), 0);
		Ratings ratings = new Ratings(0, 0, new ArrayList<>(Arrays.asList(null, null, null, null)),
				new ArrayList<>(Arrays.asList(null, null)), null, 0, 0, List.of(0, 0, 0, 0, 0), 0, 0,
				List.of());
		return new AdminReportContent(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-22"),
				LocalDate.parse("2026-12-22"), null, true, true, List.of(part), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), ratings, List.of(), List.of(), new Actions(0, 0, 0, 0), 0);
	}

	private static TopicRow topic(String label, int requests, int accepted, int held, int minutes, int startups,
			int mentors, Double average, int ratings, boolean scores) {
		return new TopicRow(label, requests, accepted, held, minutes, startups, mentors, scores ? average : null,
				scores ? ratings : 0);
	}

	/** The same id for the same name, as the rows of one team or mentor share theirs. */
	static UUID id(String name) {
		return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
	}

	private static TeamRow team(String program, String team, String leader, String maturity, String sector,
			String funding, int requests, int held, int minutes) {
		return new TeamRow(id(team), program, team, leader, maturity, sector, funding, requests, held, minutes);
	}

	private static RequestRow request(String program, String team, String mentor, String topic,
			MentorshipRequestStatus status, String day, boolean outcome) {
		return new RequestRow(id(team), program, team, mentor, topic, status, LocalDate.parse(day), outcome,
				status == MentorshipRequestStatus.ACCEPTED ? 2.5 : null,
				status == MentorshipRequestStatus.ACCEPTED ? 7.0 : null);
	}

	private static MeetingRow meeting(String program, String at, String team, String mentor, int minutes,
			MeetingListStatus status) {
		return new MeetingRow(id(program + at + team), id(team), id(mentor), program, LocalDateTime.parse(at), team,
				mentor, EXPERTISE.getOrDefault(mentor, ""),
				minutes,
				status, MeetingMode.ONLINE,
				status == MeetingListStatus.CANCELLED ? MeetingCancelCategory.ILLNESS : null);
	}
}
