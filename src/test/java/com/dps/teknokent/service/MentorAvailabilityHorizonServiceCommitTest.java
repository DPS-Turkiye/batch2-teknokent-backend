package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityRuleRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

/**
 * The horizon job outside any test transaction, so that each rule really commits on its own: a rule whose commit
 * breaks the unique (mentor, start) key is rolled back and skipped, and the other rules still grow.
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MentorAvailabilityHorizonServiceCommitTest {

	private static final Instant SAVED_AT = LocalDateTime.of(LocalDate.of(2026, 11, 2), LocalTime.of(9, 0))
			.atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	private static final Instant THREE_WEEKS_LATER = SAVED_AT.plus(Duration.ofDays(21));

	@Autowired
	private AppUserRepository appUserRepository;
	@Autowired
	private MentorAvailabilityRuleRepository ruleRepository;
	@Autowired
	private MentorAvailabilitySlotRepository slotRepository;
	@Autowired
	private MentorAvailabilityExceptionRepository exceptionRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;

	private TransactionTemplate committing;
	private AppUser mentor;
	private MentorAvailabilityRule tuesdays;
	private MentorAvailabilityRule wednesdays;

	@BeforeEach
	void setUp() {
		committing = new TransactionTemplate(transactionManager);
		committing.executeWithoutResult(status -> {
			mentor = new AppUser();
			mentor.setEmail("horizon-commit-mentor@example.com");
			mentor.setFullName("Horizon Commit Mentor");
			mentor.setRole(UserRole.MENTOR);
			mentor = appUserRepository.save(mentor);
			tuesdays = ruleRepository.save(rule(DayOfWeek.TUESDAY));
			wednesdays = ruleRepository.save(rule(DayOfWeek.WEDNESDAY));
		});
	}

	@AfterEach
	void tearDown() {
		committing.executeWithoutResult(status -> {
			slotRepository.deleteAll(slotRepository.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentor.getId(),
					Instant.EPOCH));
			ruleRepository.deleteAll(List.of(tuesdays, wednesdays));
			appUserRepository.deleteById(mentor.getId());
		});
	}

	@Test
	void aRuleWhoseCommitBreaksTheUniqueKeyIsRolledBackAndTheOthersStillGrow() {
		Clock clock = Clock.fixed(THREE_WEEKS_LATER, ZoneOffset.UTC);
		AvailabilitySlotGenerator doublingTuesdays = new AvailabilitySlotGenerator(slotRepository, exceptionRepository,
				clock) {
			@Override
			public int materialise(AppUser owner, MentorAvailabilityRule rule, Instant from, Instant until) {
				int added = super.materialise(owner, rule, from, until);
				if (rule.getId().equals(tuesdays.getId())) {
					// What a second instance or a hand-added slot would do between the check and the insert.
					MentorAvailabilitySlot twin = new MentorAvailabilitySlot();
					twin.setMentor(owner);
					twin.setStartsAt(slotRepository.findLatestStartByRuleId(rule.getId()).orElse(from));
					twin.setDurationMinutes(60);
					slotRepository.save(twin);
				}
				return added;
			}
		};

		int added = new MentorAvailabilityHorizonService(ruleRepository, slotRepository, doublingTuesdays,
				transactionManager, clock).extendAll();

		assertThat(added).isEqualTo(6);
		assertThat(slotRepository.findByRuleIdAndStartsAtAfter(tuesdays.getId(), Instant.EPOCH)).isEmpty();
		assertThat(slotRepository.findByRuleIdAndStartsAtAfter(wednesdays.getId(), Instant.EPOCH)).hasSize(6);
	}

	private MentorAvailabilityRule rule(DayOfWeek day) {
		MentorAvailabilityRule rule = new MentorAvailabilityRule();
		rule.setMentor(mentor);
		rule.setDay(day);
		rule.setStartTime(LocalTime.of(14, 0));
		rule.setEndTime(LocalTime.of(16, 0));
		rule.setSlotMinutes(60);
		rule.setCreatedAt(SAVED_AT);
		return rule;
	}
}
