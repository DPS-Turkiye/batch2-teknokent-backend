package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.ProgramEventKind;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.domain.WeekVisibility;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramEvent;
import com.dps.teknokent.entity.ProgramSpecialDay;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.entity.ProgramWeek;
import com.dps.teknokent.entity.ProgramWeekSession;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramEventRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramSpecialDayRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.repository.ProgramWeekRepository;
import com.dps.teknokent.service.ActivityMailService;
import com.dps.teknokent.service.ProgramClashService;
import com.dps.teknokent.util.MeetingSlotTimes;

/** A startup in two programs: who is told when their sessions overlap, what they read, and that it comes once. */
@SpringBootTest
@Transactional
class ProgramClashIntegrationTest {

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	@Autowired
	private ProgramClashService clashService;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private ProgramWeekRepository weekRepository;
	@Autowired
	private ProgramEventRepository eventRepository;
	@Autowired
	private ProgramSpecialDayRepository specialDayRepository;
	@Autowired
	private NotificationRepository notificationRepository;
	@MockitoBean
	private ActivityMailService mail;

	private final LocalDate today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
	private final LocalDate nextWeek = today.plusDays(7);
	private AppUser growthCoordinator;
	private AppUser buildCoordinator;
	private AppUser founder;
	private AppUser teammate;
	private Program growth;
	private Program build;
	private Organization team;

	@BeforeEach
	void setUp() {
		AppUser admin = user("Admin Test", UserRole.ADMIN, null);
		growthCoordinator = user("Büyüme Koordinatörü", UserRole.COORDINATOR, null);
		buildCoordinator = user("Build Coordinator", UserRole.COORDINATOR, null);
		buildCoordinator.setPreferredLanguage(AppLanguage.EN);
		growth = program("Growth Circuit", admin, growthCoordinator);
		build = program("Build", admin, buildCoordinator);
		team = new Organization();
		team.setName("Döngü");
		team = organizationRepository.saveAndFlush(team);
		founder = user("Gülse Buran", UserRole.MENTEE, team);
		teammate = user("Mert Kaya", UserRole.MENTEE, team);
		joins(growth);
		joins(build);
	}

	@Test
	void bothCoordinatorsAreToldInTheAppAndByMailAndTheTeamInTheAppOnly() {
		week(growth, 1, WeekVisibility.AUTO, session(nextWeek, "18:00", "20:00", "PMF"));
		week(build, 1, WeekVisibility.AUTO, session(nextWeek, "19:00", "21:00", "Demo"));

		clashService.notifyNewClashes();

		String day = DAY.format(nextWeek);
		for (AppUser reader : List.of(growthCoordinator, founder, teammate)) {
			assertThat(noticesOf(reader)).singleElement().satisfies(notice -> {
				assertThat(notice.getTitle()).isEqualTo("Program oturumları çakışıyor");
				assertThat(notice.getBody()).contains("Döngü", day, "Growth Circuit “PMF” (18:00–20:00)",
						"Build “Demo” (19:00–21:00)");
			});
		}
		assertThat(noticesOf(buildCoordinator)).singleElement().satisfies(notice -> {
			assertThat(notice.getTitle()).isEqualTo("Program sessions clash");
			assertThat(notice.getHref()).isEqualTo("/coordinator/calendar");
		});
		assertThat(noticesOf(founder).getFirst().getHref()).isEqualTo("/calendar");
		verifyMailed(growthCoordinator, 1);
		verifyMailed(buildCoordinator, 1);
		verifyMailed(founder, 0);
		verifyMailed(teammate, 0);
	}

	@Test
	void aClashIsSentOnceEvenAfterThePlanIsSavedAgainAndANewTimeIsANewClash() {
		week(growth, 1, WeekVisibility.AUTO, session(nextWeek, "18:00", "20:00", "PMF"));
		week(build, 1, WeekVisibility.AUTO, session(nextWeek, "19:00", "21:00", "Demo"));
		clashService.notifyNewClashes();
		clashService.notifyNewClashes();
		replan(build, session(nextWeek, "19:00", "21:00", "Demo provası"));
		clashService.notifyNewClashes();
		assertThat(noticesOf(founder)).hasSize(1);
		assertThat(noticesOf(growthCoordinator)).hasSize(1);

		replan(build, session(nextWeek, "19:30", "21:00", "Demo provası"));
		clashService.notifyNewClashes();

		assertThat(noticesOf(founder)).hasSize(2);
		assertThat(noticesOf(growthCoordinator)).hasSize(2);
	}

	@Test
	void clashesFoundTogetherComeInOneMessage() {
		week(growth, 1, WeekVisibility.AUTO, session(nextWeek, "18:00", "20:00", "PMF"),
				session(nextWeek.plusDays(7), "18:00", "20:00", "Satış"));
		week(build, 1, WeekVisibility.AUTO, session(nextWeek, "19:00", "21:00", "Demo"),
				session(nextWeek.plusDays(7), "19:00", "21:00", "Pitch"));

		clashService.notifyNewClashes();

		assertThat(noticesOf(founder)).singleElement()
				.satisfies(notice -> assertThat(notice.getBody()).contains("PMF", "Demo", "Satış", "Pitch"));
		verifyMailed(growthCoordinator, 1);
	}

	@Test
	void aLongListGoesOnInAnotherNotificationButInOneMail() {
		ProgramWeekSession[] lessons = new ProgramWeekSession[8];
		ProgramWeekSession[] demos = new ProgramWeekSession[8];
		for (int i = 0; i < 8; i++) {
			lessons[i] = session(nextWeek.plusDays(i), "18:00", "20:00", "Yapılandırılmış eğitim " + i);
			demos[i] = session(nextWeek.plusDays(i), "19:00", "21:00", "Demo provası " + i);
		}
		week(growth, 1, WeekVisibility.AUTO, lessons);
		week(build, 1, WeekVisibility.AUTO, demos);

		clashService.notifyNewClashes();
		clashService.notifyNewClashes();

		for (AppUser reader : List.of(founder, growthCoordinator)) {
			List<Notification> notices = noticesOf(reader);
			assertThat(notices).hasSizeGreaterThan(1)
					.allSatisfy(notice -> assertThat(notice.getBody()).contains("Döngü").doesNotEndWith("…"));
			String all = notices.stream().map(Notification::getBody).collect(Collectors.joining("\n"));
			for (int i = 0; i < 8; i++) {
				assertThat(all).containsOnlyOnce("Demo provası " + i);
			}
		}
		verifyMailed(growthCoordinator, 1);
		verify(mail).send(argThat(user -> user != null && user.getId().equals(growthCoordinator.getId())), any(),
				any(), any(), any(), contains("Demo provası 7"));
	}

	@Test
	void anEventAlreadyRunningClashesWithASessionStillAhead() {
		ProgramEvent bootcamp = event(growth, ProgramEventKind.EVENT, "Bootcamp", today.minusDays(1));
		bootcamp.setEndsAt(today.plusDays(2).atTime(18, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant());
		eventRepository.saveAndFlush(bootcamp);
		week(build, 1, WeekVisibility.AUTO, session(today.plusDays(1), "10:00", "12:00", "Demo"));

		clashService.notifyNewClashes();

		assertThat(noticesOf(founder)).singleElement()
				.satisfies(notice -> assertThat(notice.getBody()).contains("Bootcamp", "Demo"));
	}

	@Test
	void aHiddenWeeksClashGoesToTheCoordinatorsAndToTheTeamOnceTheWeekIsShown() {
		week(growth, 1, WeekVisibility.HIDDEN, session(nextWeek, "18:00", "20:00", "PMF"));
		week(build, 1, WeekVisibility.AUTO, session(nextWeek, "19:00", "21:00", "Demo"));

		clashService.notifyNewClashes();
		assertThat(noticesOf(growthCoordinator)).hasSize(1);
		assertThat(noticesOf(founder)).isEmpty();

		ProgramWeek hidden = weekRepository.findByProgramIdAndWeekNumber(growth.getId(), 1).orElseThrow();
		hidden.setMenteeVisibility(WeekVisibility.AUTO);
		weekRepository.saveAndFlush(hidden);
		clashService.notifyNewClashes();
		clashService.notifyNewClashes();

		assertThat(noticesOf(founder)).hasSize(1);
		assertThat(noticesOf(growthCoordinator)).hasSize(1);
	}

	@Test
	void eventsAndAllDaySpecialDaysCountAndDeadlinesDoNot() {
		event(growth, ProgramEventKind.DEADLINE, "Rapor teslimi", nextWeek);
		event(growth, ProgramEventKind.EVENT, "Panel", nextWeek.plusDays(1));
		specialDay(build, nextWeek, "Bootcamp");
		specialDay(build, nextWeek.plusDays(1), "Demo günü");

		clashService.notifyNewClashes();

		assertThat(noticesOf(founder)).singleElement().satisfies(notice -> assertThat(notice.getBody())
				.contains("Panel", "Build “Demo günü” (tüm gün)").doesNotContain("Rapor teslimi", "Bootcamp"));
	}

	@Test
	void nobodyIsToldAboutAPastSessionAnArchivedProgramOrATeamInOneProgram() {
		week(growth, 1, WeekVisibility.AUTO, session(today.minusDays(1), "18:00", "20:00", "Dün"));
		week(build, 1, WeekVisibility.AUTO, session(today.minusDays(1), "18:00", "20:00", "Dün de"));
		clashService.notifyNewClashes();
		assertThat(noticesOf(founder)).isEmpty();

		replan(growth, session(nextWeek, "18:00", "20:00", "PMF"));
		replan(build, session(nextWeek, "18:00", "20:00", "Demo"));
		build.setStatus(ProgramStatus.COMPLETED);
		programRepository.saveAndFlush(build);
		clashService.notifyNewClashes();
		assertThat(noticesOf(founder)).isEmpty();

		build.setStatus(ProgramStatus.ACTIVE);
		programRepository.saveAndFlush(build);
		programStartupRepository.findByProgramIdAndOrganizationId(build.getId(), team.getId())
				.ifPresent(programStartupRepository::delete);
		programStartupRepository.flush();
		clashService.notifyNewClashes();
		assertThat(noticesOf(founder)).isEmpty();
		assertThat(noticesOf(growthCoordinator)).isEmpty();
	}

	@Test
	void someoneWhoRunsBothProgramsIsToldOnceAndAPendingMemberNotAtAll() {
		coordinates(growthCoordinator, build);
		teammate.setStatus(UserAccountStatus.PENDING);
		userRepository.saveAndFlush(teammate);
		week(growth, 1, WeekVisibility.AUTO, session(nextWeek, "18:00", "20:00", "PMF"));
		week(build, 1, WeekVisibility.AUTO, session(nextWeek, "18:00", null, "Demo"));

		clashService.notifyNewClashes();

		assertThat(noticesOf(growthCoordinator)).singleElement()
				.satisfies(notice -> assertThat(notice.getBody()).contains("Build “Demo” (18:00)"));
		assertThat(noticesOf(teammate)).isEmpty();
	}

	private void verifyMailed(AppUser reader, int count) {
		verify(mail, count == 0 ? never() : times(count)).send(
				argThat(user -> user != null && user.getId().equals(reader.getId())), any(), eq("mail.notification"),
				any(), any(), contains("Döngü"));
	}

	private List<Notification> noticesOf(AppUser reader) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(reader.getId());
	}

	private static ProgramWeekSession session(LocalDate day, String start, String end, String title) {
		return new ProgramWeekSession(day, LocalTime.parse(start), end == null ? null : LocalTime.parse(end), null,
				title);
	}

	/** Saves the plan the way the coordinator's screen does: the old rows go, new ones come. */
	private void replan(Program program, ProgramWeekSession... sessions) {
		weekRepository.deleteByProgramId(program.getId());
		weekRepository.flush();
		week(program, 1, WeekVisibility.AUTO, sessions);
	}

	private void week(Program program, int number, WeekVisibility visibility, ProgramWeekSession... sessions) {
		ProgramWeek week = new ProgramWeek();
		week.setId(UUID.randomUUID());
		week.setProgramId(program.getId());
		week.setWeekNumber(number);
		week.setTitle("Hafta " + number);
		week.setSessions(new ArrayList<>(List.of(sessions)));
		week.setMenteeVisibility(visibility);
		week.setUpdatedAt(Instant.now());
		weekRepository.saveAndFlush(week);
	}

	private ProgramEvent event(Program program, ProgramEventKind kind, String title, LocalDate day) {
		ProgramEvent event = new ProgramEvent();
		event.setId(UUID.randomUUID());
		event.setProgramId(program.getId());
		event.setKind(kind);
		event.setTitle(title);
		event.setStartsAt(day.atTime(14, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant());
		event.setCreatedAt(Instant.now());
		return eventRepository.saveAndFlush(event);
	}

	private void specialDay(Program program, LocalDate date, String title) {
		ProgramSpecialDay day = new ProgramSpecialDay();
		day.setId(UUID.randomUUID());
		day.setProgramId(program.getId());
		day.setDate(date);
		day.setTitle(title);
		day.setDetails("");
		day.setUpdatedAt(Instant.now());
		specialDayRepository.saveAndFlush(day);
	}

	private AppUser user(String name, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@clash.test");
		user.setRole(role);
		user.setOrganization(organization);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name, AppUser createdBy, AppUser coordinator) {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName(name);
		program.setCreatedBy(createdBy.getId());
		program.setCreatedAt(Instant.now());
		program.setStatus(ProgramStatus.ACTIVE);
		program.setStartDate(today.minusDays(7));
		program.setEndDate(today.plusDays(60));
		programRepository.saveAndFlush(program);
		coordinates(coordinator, program);
		return program;
	}

	private void coordinates(AppUser coordinator, Program program) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(program.getId());
		link.setUserId(coordinator.getId());
		link.setAddedBy(coordinator.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
	}

	private void joins(Program program) {
		ProgramStartup row = new ProgramStartup();
		row.setId(UUID.randomUUID());
		row.setProgramId(program.getId());
		row.setOrganizationId(team.getId());
		row.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(row);
	}
}
