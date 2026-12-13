package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.Edition;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TimeRanges;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorHoursAnnouncement;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityRuleRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorHoursAnnouncementRepository;
import com.dps.teknokent.repository.OrganizationRepository;

/**
 * When a mentor's new hours are mailed and which of them, with a clock that moves: real transactions and tables, so
 * the recording after each save's commit and the lock two senders share are the real ones. Who gets the mail is
 * {@code MentorHoursMailIntegrationTest}'s.
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MentorHoursMailServiceTest {

	/** Monday 7 December 2026, 10:00 in Istanbul. */
	private static final Instant MONDAY_TEN = Instant.parse("2026-12-07T07:00:00Z");

	@Autowired
	private MentorHoursAnnouncementRepository announcementRepository;
	@Autowired
	private MentorAvailabilitySlotRepository slotRepository;
	@Autowired
	private MentorAvailabilityRuleRepository ruleRepository;
	@Autowired
	private MentorAvailabilityExceptionRepository exceptionRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;

	private final MovingClock clock = new MovingClock();
	private final MentorHoursAudience audience = mock(MentorHoursAudience.class);
	private final NotificationMailer mailer = mock(NotificationMailer.class);
	private final List<String> mails = new CopyOnWriteArrayList<>();

	private MentorHoursMailService service;
	private AvailabilitySlotGenerator generator;
	private AppUser mentor;
	private final List<Organization> teams = new ArrayList<>();

	@BeforeEach
	void setUp() {
		mentor = user("Ayşe Yılmaz", "hours-mentor@example.com", UserRole.MENTOR);
		AppUser mentee = new AppUser();
		mentee.setId(UUID.randomUUID());
		lenient().when(audience.of(any(), any())).thenReturn(List.of(mentee));
		lenient().doAnswer(call -> mails.add(call.getArgument(5)))
				.when(mailer).sendWithButton(any(), any(), any(), any(), any(), any());
		generator = new AvailabilitySlotGenerator(slotRepository, exceptionRepository, clock);
		service = service(true, Edition.TEKNOKENT);
	}

	@AfterEach
	void tearDown() {
		inTransaction(() -> {
			meetingRepository.deleteAll(meetingRepository.findByMentorIdOrderByScheduledAtDesc(mentor.getId()));
			slotRepository.deleteAll(slots());
			ruleRepository.deleteAll(rules());
			announcementRepository.deleteAll();
			userRepository.deleteById(mentor.getId());
			organizationRepository.deleteAll(teams);
		});
	}

	@Test
	void theHoursAMentorAlreadyHadAreNeverAnnounced() {
		inTransaction(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));

		service.sendDueMails();
		assertThat(announcementRepository.findAll()).isEmpty();

		save(() -> openWeekly(DayOfWeek.THURSDAY, 10, 11));
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).singleElement().asString()
				.startsWith("10 Aralık Perşembe: 10:00–11:00\n17 Aralık Perşembe: 10:00–11:00\n")
				.doesNotContain("Salı");
	}

	@Test
	void severalSavesAreOneMailOnceTheMentorHasStopped() {
		save(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		waitAndSend(Duration.ofMinutes(10));
		save(() -> openOnce("2026-12-09T06:00:00Z"));
		waitAndSend(Duration.ofMinutes(14));
		assertThat(mails).isEmpty();

		waitAndSend(Duration.ofMinutes(1));
		waitAndSend(Duration.ofMinutes(1));

		assertThat(mails).singleElement().asString()
				.startsWith(
						"8 Aralık Salı: 14:00–16:00\n9 Aralık Çarşamba: 09:00–10:00\n15 Aralık Salı: 14:00–16:00\n");
	}

	@Test
	void hoursTakenBackBeforeTheMailAreNotInIt() {
		save(() -> openOnce("2026-12-09T06:00:00Z"));
		save(() -> openOnce("2026-12-10T06:00:00Z"));
		save(() -> slotRepository.delete(slots().getFirst()));
		waitAndSend(Duration.ofMinutes(15));
		assertThat(mails).containsExactly("10 Aralık Perşembe: 09:00–10:00");
	}

	@Test
	void takingEverythingBackSendsNothing() {
		save(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		save(this::closeWeekly);
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).isEmpty();
		assertThat(row().getChangedAt()).isNull();
		assertThat(row().getMailedAt()).isNull();
	}

	@Test
	void replacingTheSameHoursADayLaterIsNotNewThoughItReachesFurther() {
		inTransaction(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		clock.move(Duration.ofDays(6));

		// As the settings page saves: every rule removed and made again, up to eight weeks from now.
		save(() -> {
			closeWeekly();
			openWeekly(DayOfWeek.TUESDAY, 14, 16);
		});
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).isEmpty();
	}

	@Test
	void cuttingTheSameHoursIntoOtherLengthsIsNotNewButLongerHoursAre() {
		inTransaction(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		save(() -> {
			closeWeekly();
			openWeekly(DayOfWeek.TUESDAY, 14, 18, 30);
		});
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).singleElement().asString().startsWith("8 Aralık Salı: 16:00–18:00\n15 Aralık Salı:");
	}

	@Test
	void hoursRemovedInOneSittingAndPutBackInAnotherAreNotNew() {
		inTransaction(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		save(this::closeWeekly);
		waitAndSend(Duration.ofMinutes(15));
		save(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).isEmpty();
	}

	@Test
	void theJobThatExtendsTheWeeksAnnouncesNothing() {
		save(() -> openWeekly(DayOfWeek.TUESDAY, 14, 16));
		waitAndSend(Duration.ofMinutes(15));
		mails.clear();

		// It runs while a change waits, too: the weeks it adds are too far ahead to look new.
		save(() -> openOnce("2026-12-09T06:00:00Z"));
		for (int day = 0; day < 30; day++) {
			clock.move(Duration.ofDays(1));
			horizon().extendAll();
			service.sendDueMails();
		}
		assertThat(slots()).hasSizeGreaterThan(16);
		assertThat(mails).containsExactly("9 Aralık Çarşamba: 09:00–10:00");
		mails.clear();

		save(() -> openOnce("2027-01-08T06:00:00Z"));
		waitAndSend(Duration.ofMinutes(15));
		assertThat(mails).containsExactly("8 Ocak Cuma: 09:00–10:00");
	}

	@Test
	void aSecondChangeWithinADayWaitsAndIsInTheNextMail() {
		save(() -> openOnce("2026-12-10T06:00:00Z"));
		waitAndSend(Duration.ofMinutes(15));
		assertThat(mails).hasSize(1);
		save(() -> openOnce("2026-12-11T06:00:00Z"));
		waitAndSend(Duration.ofHours(1));
		save(() -> openOnce("2026-12-14T06:00:00Z"));
		waitAndSend(Duration.ofHours(22));
		assertThat(mails).hasSize(1);

		waitAndSend(Duration.ofHours(1));

		assertThat(mails).containsExactly("10 Aralık Perşembe: 09:00–10:00",
				"11 Aralık Cuma: 09:00–10:00\n14 Aralık Pazartesi: 09:00–10:00");
	}

	@Test
	void bookedTimesAndTimesTooCloseToBookAreLeftOut() {
		save(() -> {
			openOnce("2026-12-07T11:10:00Z"); // 14:10 on the same day: under four hours away when the mail leaves.
			openOnce("2026-12-09T06:00:00Z");
			openOnce("2026-12-10T06:00:00Z");
		});
		// Booked from 09:30 to 10:15, so the 09:00-10:00 slot is taken although no meeting starts with it.
		inTransaction(() -> book("2026-12-09T06:30:00Z"));
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).containsExactly("10 Aralık Perşembe: 09:00–10:00");
	}

	@Test
	void withNobodyToTellTheHoursAreSettledAndTheDayIsNotSpent() {
		when(audience.of(any(), any())).thenReturn(List.of());
		save(() -> openOnce("2026-12-10T06:00:00Z"));
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).isEmpty();
		assertThat(row().getChangedAt()).isNull();
		assertThat(row().getMailedAt()).isNull();
		assertThat(row().known().contains(Instant.parse("2026-12-10T06:00:00Z"))).isTrue();
	}

	@Test
	void aChangeLeftWaitingForDaysIsSettledWithoutAMail() {
		save(() -> openOnce("2026-12-21T06:00:00Z"));
		waitAndSend(Duration.ofDays(3));

		assertThat(mails).isEmpty();
		assertThat(row().getChangedAt()).isNull();
	}

	@Test
	void aMentorWhoWasEditingWhenTheMailsWentOffStartsAfreshWhenTheyAreBackOn() {
		save(() -> openOnce("2026-12-21T06:00:00Z"));
		clock.move(Duration.ofDays(7));
		inTransaction(() -> openOnce("2026-12-22T06:00:00Z"));
		save(() -> openOnce("2026-12-23T06:00:00Z"));
		waitAndSend(Duration.ofMinutes(15));

		assertThat(mails).containsExactly("23 Aralık Çarşamba: 09:00–10:00");
	}

	@Test
	void turnedOffNothingIsNotedAndNothingIsSent() {
		for (MentorHoursMailService off : List.of(service(false, Edition.TEKNOKENT), service(true, Edition.ODTU))) {
			inTransaction(() -> {
				off.beforeChange(mentor.getId());
				openOnce("2026-12-10T06:00:00Z");
			});
			assertThat(announcementRepository.findAll()).isEmpty();
			inTransaction(() -> slotRepository.deleteAll(slots()));
		}
		save(() -> openOnce("2026-12-10T06:00:00Z"));
		clock.move(Duration.ofMinutes(15));

		service(false, Edition.TEKNOKENT).sendDueMails();
		service(true, Edition.ODTU).sendDueMails();

		assertThat(mails).isEmpty();
	}

	@Test
	void aSaveThatRollsBackLeavesNoTrace() {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			service.beforeChange(mentor.getId());
			openOnce("2026-12-10T06:00:00Z");
			status.setRollbackOnly();
		});

		assertThat(announcementRepository.findAll()).isEmpty();
	}

	@Test
	void ofTwoInstancesAtOnceOnlyOneSends() throws Exception {
		save(() -> openOnce("2026-12-10T06:00:00Z"));
		clock.move(Duration.ofMinutes(15));
		CountDownLatch sending = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		doAnswer(call -> {
			mails.add(call.getArgument(5));
			sending.countDown();
			assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
			return null;
		}).when(mailer).sendWithButton(any(), any(), any(), any(), any(), any());

		CompletableFuture<Void> first = CompletableFuture.runAsync(service::sendDueMails);
		assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<Void> second = CompletableFuture
				.runAsync(service(true, Edition.TEKNOKENT)::sendDueMails);
		Thread.sleep(300);
		boolean waitedForTheLock = !second.isDone();
		release.countDown();
		first.get(10, TimeUnit.SECONDS);
		second.get(10, TimeUnit.SECONDS);

		assertThat(waitedForTheLock).isTrue();
		assertThat(mails).hasSize(1);
	}

	@Test
	void aMailThatCannotBeQueuedLeavesTheChangeWaitingForTheNextRun() {
		save(() -> openOnce("2026-12-10T06:00:00Z"));
		when(audience.of(any(), any())).thenThrow(new IllegalStateException("database away"));
		waitAndSend(Duration.ofMinutes(15));

		assertThat(row().getChangedAt()).isNotNull();
		assertThat(row().getMailedAt()).isNull();
	}

	@Test
	void aLongListEndsWithHowManyMoreDaysThereAre() {
		TimeRanges tenDays = TimeRanges.of(IntStream.range(0, 10)
				.mapToObj(day -> TimeRanges.Range.of(MONDAY_TEN.plus(Duration.ofDays(day)), 60)).toList());

		assertThat(MentorHoursMailService.lines(tenDays, AppLanguage.TR).lines())
				.hasSize(9).startsWith("7 Aralık Pazartesi: 10:00–11:00").endsWith("ve 2 gün daha");
		assertThat(MentorHoursMailService.lines(tenDays, AppLanguage.EN).lines())
				.startsWith("Monday, 7 December: 10:00–11:00").endsWith("and 2 more days");
		TimeRanges nineDays = TimeRanges.of(tenDays.list().subList(0, 9));
		assertThat(MentorHoursMailService.lines(nineDays, AppLanguage.EN).lines())
				.hasSize(9).endsWith("Tuesday, 15 December: 10:00–11:00");
	}

	/** One save of the mentor's: the hours noted first, then changed, in one transaction. */
	private void save(Runnable change) {
		inTransaction(() -> {
			service.beforeChange(mentor.getId());
			change.run();
			// The settings page's save goes through the other ones, each of which says so again.
			service.beforeChange(mentor.getId());
		});
	}

	private void waitAndSend(Duration time) {
		clock.move(time);
		service.sendDueMails();
	}

	private void openWeekly(DayOfWeek day, int from, int to) {
		openWeekly(day, from, to, 60);
	}

	private void openWeekly(DayOfWeek day, int from, int to, int minutes) {
		MentorAvailabilityRule rule = new MentorAvailabilityRule();
		rule.setMentor(mentor);
		rule.setDay(day);
		rule.setStartTime(LocalTime.of(from, 0));
		rule.setEndTime(LocalTime.of(to, 0));
		rule.setSlotMinutes(minutes);
		rule.setCreatedAt(clock.instant());
		generator.materialise(mentor, ruleRepository.saveAndFlush(rule));
	}

	private void closeWeekly() {
		slotRepository.deleteAll(slots());
		slotRepository.flush();
		ruleRepository.deleteAll(rules());
		ruleRepository.flush();
	}

	private void openOnce(String startsAt) {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setMentor(mentor);
		slot.setStartsAt(Instant.parse(startsAt));
		slot.setDurationMinutes(60);
		slotRepository.saveAndFlush(slot);
	}

	private void book(String startsAt) {
		Organization team = new Organization();
		team.setName("Terra");
		Meeting meeting = new Meeting();
		teams.add(organizationRepository.saveAndFlush(team));
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(Instant.parse(startsAt));
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meetingRepository.saveAndFlush(meeting);
	}

	private List<MentorAvailabilitySlot> slots() {
		return slotRepository.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentor.getId(), Instant.EPOCH);
	}

	private List<MentorAvailabilityRule> rules() {
		return ruleRepository.findByMentorIdOrderByDayOfWeekAscStartTimeAsc(mentor.getId());
	}

	private MentorHoursAnnouncement row() {
		return announcementRepository.findById(mentor.getId()).orElseThrow();
	}

	private AppUser user(String name, String email, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(email);
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private void inTransaction(Runnable work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
	}

	private MentorHoursMailService service(boolean enabled, Edition edition) {
		return new MentorHoursMailService(announcementRepository, slotRepository, userRepository, audience,
				new MentorCalendarGuard(meetingRepository, userRepository), mailer, new EditionService(edition.name()),
				enabled, transactionManager, clock);
	}

	private MentorAvailabilityHorizonService horizon() {
		return new MentorAvailabilityHorizonService(ruleRepository, slotRepository, generator, transactionManager,
				clock);
	}

	private static final class MovingClock extends Clock {

		private Instant now = MONDAY_TEN;

		private void move(Duration by) {
			now = now.plus(by);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}
	}
}
