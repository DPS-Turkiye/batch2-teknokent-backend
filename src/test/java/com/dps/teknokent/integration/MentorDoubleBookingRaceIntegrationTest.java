package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.service.MentorCalendarGuard;
import com.dps.teknokent.service.TranscriptBotCapacityService;

/** Two teams booking one mentor at once, each in its own real transaction (Trello #151). */
@SpringBootTest
class MentorDoubleBookingRaceIntegrationTest {

	@Autowired
	private MentorCalendarGuard guard;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private TranscriptBotCapacityService transcriptBotCapacity;
	@Autowired
	private PlatformTransactionManager transactionManager;

	private final List<Organization> teams = new ArrayList<>();
	private AppUser mentor;
	private Instant start;

	@BeforeEach
	void setUp() {
		AppUser user = new AppUser();
		user.setFullName("Race Mentor");
		user.setEmail(UUID.randomUUID() + "@double-booking.test");
		user.setRole(UserRole.MENTOR);
		mentor = userRepository.saveAndFlush(user);
		for (String name : List.of("Ekip A", "Ekip B")) {
			Organization team = new Organization();
			team.setName(name);
			teams.add(organizationRepository.saveAndFlush(team));
		}
		start = Instant.now().plus(Duration.ofDays(3)).truncatedTo(ChronoUnit.MINUTES);
	}

	@AfterEach
	void tearDown() {
		meetingRepository.deleteAll(meetingRepository.findByMentorIdOrderByScheduledAtDesc(mentor.getId()));
		organizationRepository.deleteAll(teams);
		userRepository.delete(mentor);
	}

	@Test
	void theSecondBookingWaitsForTheFirstAndThenIsRefused() throws Exception {
		CountDownLatch booked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> first = CompletableFuture.runAsync(() -> inTransaction(() -> {
			book(teams.get(0), start, MeetingStatus.SCHEDULED);
			booked.countDown();
			await(release);
		}));
		assertThat(booked.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<Void> second = CompletableFuture.runAsync(
				() -> inTransaction(() -> book(teams.get(1), start.plus(Duration.ofMinutes(15)),
						MeetingStatus.SCHEDULED)));
		Thread.sleep(300);
		boolean waitedForTheLock = !second.isDone();
		release.countDown();
		first.get(10, TimeUnit.SECONDS);

		assertThat(waitedForTheLock).isTrue();
		assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ConflictException.class);
		assertThat(meetingRepository.findByMentorIdOrderByScheduledAtDesc(mentor.getId())).hasSize(1);
	}

	@Test
	void aCancelledMeetingDoesNotHoldItsTime() {
		inTransaction(() -> meetingRepository.saveAndFlush(meeting(teams.get(0), start, MeetingStatus.CANCELLED)));

		assertThatCode(() -> inTransaction(() -> book(teams.get(1), start, MeetingStatus.SCHEDULED)))
				.doesNotThrowAnyException();
	}

	// A session's copy to a busy mentor, or one with no free bot, is skipped and the rest of the session saved.
	@Test
	void aRefusalTheCallerCatchesLeavesItsTransactionFreeToCommit() {
		inTransaction(() -> book(teams.get(0), start, MeetingStatus.SCHEDULED));
		for (int i = 0; i < 3; i++) {
			Meeting recorded = meeting(teams.get(1), start.plus(Duration.ofHours(4)), MeetingStatus.SCHEDULED);
			recorded.setTranscribeRequested(true);
			recorded.setMeetLink("https://meet.google.com/full-room-" + i);
			inTransaction(() -> meetingRepository.saveAndFlush(recorded));
		}
		Meeting noBotLeft = meeting(teams.get(1), start.plus(Duration.ofHours(4)), MeetingStatus.SCHEDULED);
		noBotLeft.setTranscribeRequested(true);
		noBotLeft.setMeetLink("https://meet.google.com/one-more");

		assertThatCode(() -> inTransaction(() -> {
			assertThatThrownBy(() -> book(teams.get(1), start, MeetingStatus.SCHEDULED))
					.isInstanceOf(ConflictException.class);
			assertThatThrownBy(() -> transcriptBotCapacity.requireSlot(noBotLeft))
					.isInstanceOf(ConflictException.class);
			meetingRepository.saveAndFlush(meeting(teams.get(1), start.plus(Duration.ofHours(2)),
					MeetingStatus.SCHEDULED));
		})).doesNotThrowAnyException();
		assertThat(meetingRepository.findByMentorIdOrderByScheduledAtDesc(mentor.getId())).hasSize(5);
	}

	// H2 has no advisory locks; the test datasource registers a stand-in so the recorded-booking path runs here.
	@Test
	void theRecordedBookingLockRunsOnTheTestDatabase() {
		inTransaction(() -> assertThat(meetingRepository.lockRecordedBookings(1L)).isEqualTo(1L));
	}

	private void book(Organization team, Instant at, MeetingStatus status) {
		Meeting meeting = meeting(team, at, status);
		guard.requireFree(meeting);
		meetingRepository.saveAndFlush(meeting);
	}

	private Meeting meeting(Organization team, Instant at, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(status);
		return meeting;
	}

	private void inTransaction(Runnable work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}
}
