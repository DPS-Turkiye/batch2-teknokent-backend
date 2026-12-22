package com.dps.teknokent.service;

import java.text.Collator;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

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

/**
 * An invented report as long as a real one, with 68 teams in two programs, for the page breaks. The totals are added up
 * from the rows, so they agree; the fixed seed makes it the same every time.
 */
final class AdminReportLargeSample {

	private static final List<String> MATURITIES = List.of("Fikir", "Prototip", "MVP", "Gelir", "Büyüme");
	private static final List<MentorshipRequestStatus> OTHER_STATUSES = List.of(MentorshipRequestStatus.PENDING,
			MentorshipRequestStatus.MORE_INFO_REQUESTED, MentorshipRequestStatus.COUNTER_PROPOSED,
			MentorshipRequestStatus.DECLINED, MentorshipRequestStatus.WITHDRAWN);
	private static final List<String> SECTORS = List.of("SaaS", "Yapay Zekâ", "HealthTech", "Donanım", "EdTech",
			"FinTech");
	private static final List<String> FUNDING = List.of("Kendi kaynaklarıyla", "Pre-seed", "Seed");
	private static final LocalDate TODAY = LocalDate.parse("2026-12-22");

	private record Mentor(String name, String label, List<String> areas) {
	}

	private static final List<Mentor> MENTORS = List.of(
			new Mentor("Oğuz Kılıç", "Yatırım", List.of("Finansman", "Yatırım Süreçleri")),
			new Mentor("Hakan Toprak", "Büyüme", List.of("İş Geliştirme", "Satış")),
			new Mentor("Leyla Şimşek", "Büyüme", List.of("Pazarlama", "Marka Yönetimi")),
			new Mentor("Zeynep Ersoy", "Tasarım", List.of("Ürün Tasarımı")),
			new Mentor("Tolga Ünver", "Teknoloji", List.of("Yapay Zekâ", "Yazılım Mimarisi", "Veri Analitiği")),
			new Mentor("Nil Karaca", "Hukuk", List.of("Fikri Mülkiyet", "Şirketleşme")),
			new Mentor("Serhat Bilgin", "Teknoloji", List.of("Donanım", "Üretim Süreçleri")),
			new Mentor("Aslı Tuna", "Yatırım", List.of("Finansman", "Finansal Modelleme")),
			new Mentor("Kaan Ergin", "Büyüme", List.of("İş Geliştirme", "İhracat")),
			new Mentor("Defne Uysal", "Tasarım", List.of("Ürün Tasarımı", "Kullanıcı Araştırması")));

	/** A held or planned meeting before its feedback is added up; a null rating means no form. */
	private record Session(MeetingRow row, String area, Mentor mentor, @Nullable Integer rating) {
	}

	private AdminReportLargeSample() {
	}

	static AdminReportContent content() {
		Random random = new Random(7);
		List<TeamRow> teams = new ArrayList<>();
		teams.addAll(teams(AdminReportSamples.ATLAS, random,
				List.of("Mavi", "Akıllı", "Yeşil", "Hızlı", "Derin", "Parlak"),
				List.of("Tarla", "Rota", "Şifa", "Enerji", "Atölye", "Pusula")));
		teams.addAll(teams(AdminReportSamples.KUZEY, random,
				List.of("Kuzey", "Yeni", "Çevik", "Açık"),
				List.of("Lojistik", "Klinik", "Dükkân", "Sensör", "Arşiv", "Mutfak", "Köprü", "İklim")));

		List<RequestRow> requests = new ArrayList<>();
		List<Session> sessions = new ArrayList<>();
		for (TeamRow team : teams) {
			boolean atlas = team.program().equals(AdminReportSamples.ATLAS);
			for (int i = random.nextInt(3); i > 0; i--) {
				Mentor mentor = MENTORS.get(random.nextInt(MENTORS.size()));
				String area = mentor.areas().get(0);
				LocalDate asked = LocalDate.parse(atlas ? "2026-10-05" : "2026-11-02")
						.plusDays(random.nextInt(atlas ? 60 : 40));
				MentorshipRequestStatus status = random.nextInt(10) < 6
						? MentorshipRequestStatus.ACCEPTED
						: OTHER_STATUSES.get(random.nextInt(OTHER_STATUSES.size()));
				requests.add(new RequestRow(team.teamId(), team.program(), team.team(), mentor.name(), area, status,
						asked,
						random.nextInt(4) > 0,
						status == MentorshipRequestStatus.ACCEPTED ? (5 + random.nextInt(50)) / 10.0 : null, null));
				if (status == MentorshipRequestStatus.ACCEPTED) {
					for (int week = 1 + random.nextInt(3); week > 0; week--) {
						sessions.add(session(team, mentor, area, asked.plusDays(week * 7L), random));
					}
				}
			}
		}
		requests.replaceAll(row -> withFirstMeeting(row, sessions));
		requests.sort(Comparator.comparing(RequestRow::program).thenComparing(RequestRow::createdOn));
		sessions.sort(Comparator.comparing((Session item) -> item.row().program())
				.thenComparing(item -> item.row().startsAt()));
		List<Session> held = sessions.stream().filter(item -> item.row().status() == MeetingListStatus.HELD).toList();
		List<Integer> scores = scores(held);
		teams.replaceAll(team -> withActivity(team, requests, held));

		return new AdminReportContent(LocalDate.parse("2026-10-01"), TODAY, TODAY,
				"Bu rapor, 2026 güz dönemi yönetim toplantısı için hazırlanmıştır.",
				true, true,
				List.of(part(AdminReportSamples.ATLAS, "2026-10-01", LocalDate.parse("2027-01-15"), teams, requests,
						sessions, new Attendance(true, 11, 92, 78), new Actions(84, 51, 33, 9), 12),
						part(AdminReportSamples.KUZEY, "2026-11-01", null, teams, requests, sessions,
								new Attendance(true, 6, 71, 83), new Actions(37, 22, 15, 4), 5)),
				teams, requests,
				topics(requests, held, item -> item),
				topics(requests, held, area -> MENTORS.stream()
						.filter(mentor -> mentor.areas().get(0).equals(area)).findFirst().orElseThrow().label()),
				sessions.stream().map(Session::row).toList(),
				mentors(held),
				new Ratings(scores.size() / 4, held.size() / 2,
						IntStream.range(0, 4).mapToObj(question -> average(IntStream.range(0, scores.size())
								.filter(i -> i % 4 == question).mapToObj(scores::get).toList())).toList(),
						Arrays.asList(4.2, 3.9), average(scores), scores.size(),
						(int) scores.stream().filter(score -> score >= 4).count(),
						IntStream.rangeClosed(1, 5)
								.mapToObj(value -> (int) scores.stream().filter(score -> score == value).count())
								.toList(),
						held.size(), scores.size() / 4,
						List.of(new Count("Somut aksiyonlar belirlemek", 19),
								new Count("Yeni bir bakış açısı kazanmak", 16), new Count("Hazırlıklı", 14),
								new Count("Önceliklerimi netleştirmek", 11), new Count("Açık iletişim", 9))),
				comments(), homework(), new Actions(121, 73, 48, 13), 17);
	}

	private static List<TeamRow> teams(String program, Random random, List<String> first, List<String> second) {
		List<String> names = List.of("Deniz", "Ece", "Mert", "Selin", "Burak", "İpek", "Can", "Duru", "Emir", "Gökçe",
				"Çınar", "Şule");
		List<String> surnames = List.of("Arslan", "Yıldırım", "Kaplan", "Acar", "Demirtaş", "Güneş", "Özkan", "Işık",
				"Öztürk", "Çetin", "Şahin");
		return first.stream().flatMap(one -> second.stream().map(two -> one + " " + two))
				.sorted(Collator.getInstance(Locale.forLanguageTag("tr")))
				.map(name -> new TeamRow(AdminReportSamples.id(name), program, name,
						names.get(random.nextInt(names.size())) + " " + surnames.get(random.nextInt(surnames.size())),
						random.nextInt(9) == 0 ? null : MATURITIES.get(random.nextInt(1 + random.nextInt(5))),
						random.nextInt(6) == 0 ? null : SECTORS.get(random.nextInt(SECTORS.size())),
						random.nextInt(4) == 0 ? null : FUNDING.get(random.nextInt(1 + random.nextInt(3))), 0, 0, 0))
				.toList();
	}

	private static RequestRow withFirstMeeting(RequestRow row, List<Session> sessions) {
		Double days = sessions.stream().map(Session::row)
				.filter(item -> item.status() == MeetingListStatus.HELD && item.team().equals(row.team())
						&& row.mentor().equals(item.mentor())
						&& !item.startsAt().toLocalDate().isBefore(row.createdOn()))
				.map(item -> (double) ChronoUnit.DAYS.between(row.createdOn(), item.startsAt().toLocalDate()))
				.min(Comparator.naturalOrder()).orElse(null);
		return new RequestRow(row.teamId(), row.program(), row.team(), row.mentor(), row.topic(), row.status(),
				row.createdOn(),
				row.outcomeWritten(), row.acceptDays(), days);
	}

	private static TeamRow withActivity(TeamRow team, List<RequestRow> requests, List<Session> held) {
		List<Session> own = held.stream().filter(item -> item.row().team().equals(team.team())).toList();
		return new TeamRow(team.teamId(), team.program(), team.team(), team.leader(), team.maturity(), team.sector(),
				team.fundingStage(),
				(int) requests.stream().filter(row -> row.team().equals(team.team())).count(), own.size(),
				minutes(own));
	}

	private static Session session(TeamRow team, Mentor mentor, String area, LocalDate day, Random random) {
		MeetingListStatus status = MeetingListStatus.HELD;
		if (day.isAfter(TODAY.minusDays(1))) {
			status = MeetingListStatus.PLANNED;
		} else if (random.nextInt(10) > 6) {
			status = random.nextBoolean()
					? MeetingListStatus.UNCONFIRMED
					: random.nextBoolean() ? MeetingListStatus.CANCELLED : MeetingListStatus.NO_SHOW;
		}
		MeetingRow row = new MeetingRow(new UUID(random.nextLong(), random.nextLong()), team.teamId(),
				AdminReportSamples.id(mentor.name()), team.program(),
				day.atTime(9 + random.nextInt(8), 30 * random.nextInt(2)),
				team.team(), mentor.name(),
				String.join(", ", mentor.areas()), 30 + 15 * random.nextInt(3), status,
				random.nextInt(4) == 0 ? MeetingMode.IN_PERSON : MeetingMode.ONLINE,
				status == MeetingListStatus.CANCELLED
						? random.nextBoolean() ? MeetingCancelCategory.SCHEDULE_CONFLICT : MeetingCancelCategory.ILLNESS
						: null);
		return new Session(row, area, mentor, random.nextInt(4) == 0 ? null : 3 + random.nextInt(3));
	}

	/** Each rated meeting's one form answers the four questions around its rating. */
	private static List<Integer> scores(Collection<Session> held) {
		return held.stream().map(Session::rating).filter(rating -> rating != null)
				.flatMap(rating -> IntStream.of(rating, Math.min(5, rating + 1), rating, 5).boxed()).toList();
	}

	private static @Nullable Double average(List<Integer> scores) {
		return scores.isEmpty()
				? null
				: Math.round(scores.stream().mapToInt(Integer::intValue).average().orElse(0) * 10) / 10.0;
	}

	private static int minutes(List<Session> sessions) {
		return sessions.stream().mapToInt(item -> item.row().minutes()).sum();
	}

	private static int teamCount(List<Session> sessions) {
		return (int) sessions.stream().map(item -> item.row().team()).distinct().count();
	}

	private static ProgramPart part(String name, String start, @Nullable LocalDate end, List<TeamRow> teams,
			List<RequestRow> requests, List<Session> sessions, Attendance attendance, Actions actions, long progress) {
		List<TeamRow> own = teams.stream().filter(row -> row.program().equals(name)).toList();
		List<Session> meetings = sessions.stream().filter(item -> item.row().program().equals(name)).toList();
		List<Session> held = meetings.stream().filter(item -> item.row().status() == MeetingListStatus.HELD).toList();
		List<Integer> stages = new ArrayList<>(MATURITIES.stream()
				.map(stage -> (int) own.stream().filter(row -> stage.equals(row.maturity())).count()).toList());
		stages.add((int) own.stream().filter(row -> row.maturity() == null).count());
		return new ProgramPart(name, LocalDate.parse(start), end, own.size(),
				(int) requests.stream().filter(row -> row.program().equals(name)).count(), meetings.size(), held.size(),
				scores(held).size() / 4 + held.size() / 2, 14,
				(int) held.stream().map(Session::mentor).distinct().count(), stages, attendance, actions, progress);
	}

	private static List<TopicRow> topics(List<RequestRow> requests, List<Session> held,
			Function<String, String> topicOf) {
		return requests.stream().map(row -> topicOf.apply(row.topic())).distinct().map(topic -> {
			List<RequestRow> asked = requests.stream().filter(row -> topicOf.apply(row.topic()).equals(topic)).toList();
			List<Session> met = held.stream().filter(item -> topicOf.apply(item.area()).equals(topic)).toList();
			List<Integer> scores = scores(met);
			return new TopicRow(topic, asked.size(),
					(int) asked.stream().filter(row -> row.status() == MentorshipRequestStatus.ACCEPTED).count(),
					met.size(), minutes(met), (int) asked.stream().map(RequestRow::team).distinct().count(),
					(int) met.stream().map(Session::mentor).distinct().count(), average(scores), scores.size());
		}).sorted(Comparator.comparingInt(TopicRow::held).reversed()
				.thenComparing(Comparator.comparingInt(TopicRow::requests).reversed())).toList();
	}

	private static List<MentorRow> mentors(List<Session> held) {
		Map<Mentor, List<Session>> byMentor = held.stream().collect(Collectors.groupingBy(Session::mentor));
		return byMentor.entrySet().stream().map(entry -> {
			List<Integer> scores = scores(entry.getValue());
			return new MentorRow(entry.getKey().name(), String.join(", ", entry.getKey().areas()),
					entry.getValue().size(), minutes(entry.getValue()), teamCount(entry.getValue()), average(scores),
					scores.size());
		}).sorted(Comparator.comparingInt(MentorRow::meetings).reversed().thenComparing(MentorRow::name)).toList();
	}

	private static List<Comment> comments() {
		return List.of(
				comment(MeetingFeedbackSide.MENTEE, "2026-10",
						"Fiyatlandırma modelimizi baştan düşünmemize yardımcı oldu."),
				comment(MeetingFeedbackSide.MENTOR, "2026-10", "Ekip hazırlıklı geldi, sorular netti."),
				comment(MeetingFeedbackSide.MENTEE, "2026-11",
						"İlk müşteri görüşmeleri için soru listesi hazırladık; sonuçları bir sonraki görüşmede "
								+ "birlikte değerlendireceğiz."),
				comment(MeetingFeedbackSide.MENTEE, "2026-11", "Yatırımcı sunumunun sırasını değiştirdik."),
				comment(MeetingFeedbackSide.MENTOR, "2026-11",
						"Hedef pazarın daraltılması gerekiyor; ekip bu konuda çalışmaya istekli."),
				comment(MeetingFeedbackSide.MENTEE, "2026-11",
						"Pazarlama kanalları için somut bir liste çıkardık."),
				comment(MeetingFeedbackSide.MENTEE, "2026-12", "Patent başvurusu için izlenecek adımlar netleşti."),
				comment(MeetingFeedbackSide.MENTOR, "2026-12",
						"Prototip testleri iyi ilerliyor, üretim maliyeti yeniden hesaplanmalı."));
	}

	private static Comment comment(MeetingFeedbackSide side, String month, String text) {
		return new Comment(side, YearMonth.parse(month), text);
	}

	private static List<HomeworkRow> homework() {
		return List.of(
				homework(AdminReportSamples.ATLAS, "Değer önerisi kanvası", "2026-10-24", 36, 27, 5, 4, 82.5),
				homework(AdminReportSamples.ATLAS, "Müşteri görüşmesi özeti", "2026-11-14", 36, 22, 8, 6, 77.9),
				homework(AdminReportSamples.ATLAS, "Rakip analizi", "2026-11-28", 36, 25, 4, 7, 80.2),
				homework(AdminReportSamples.ATLAS, "Yatırımcı sunumu taslağı", "2026-12-19", 36, 19, 2, 15, null),
				homework(AdminReportSamples.KUZEY, "Finansal model taslağı", "2026-12-05", 32, 24, 3, 5, 74.0),
				homework(AdminReportSamples.KUZEY, "Satış planı", "2026-12-18", 32, 20, 1, 11, null));
	}

	private static HomeworkRow homework(String program, String title, String due, int teams, int submitted, int late,
			int missed, @Nullable Double grade) {
		return new HomeworkRow(program, title, LocalDate.parse(due), teams, submitted, late, missed, 0, grade);
	}
}
