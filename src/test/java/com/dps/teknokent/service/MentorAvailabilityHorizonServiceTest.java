package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityException;
import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityRuleRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

import jakarta.persistence.EntityManager;

/**
 * Runs the horizon job against a real persistence context inside the test's transaction, which the job joins, so
 * nothing here commits; {@link MentorAvailabilityHorizonServiceCommitTest} covers a failing commit. A Tuesday
 * 14:00-16:00 rule makes two hour-long slots a week.
 */
@DataJpaTest
class MentorAvailabilityHorizonServiceTest {

	/** Monday 2 November 2026, 09:00 in Istanbul: when the mentor saved the rule. */
	private static final Instant SAVED_AT = at(LocalDate.of(2026, 11, 2), LocalTime.of(9, 0));
	/** Three weeks later, with five weeks of the first eight left. */
	private static final Instant THREE_WEEKS_LATER = SAVED_AT.plus(Duration.ofDays(21));

	@Autowired
	private MentorAvailabilityRuleRepository ruleRepository;
	@Autowired
	private MentorAvailabilitySlotRepository slotRepository;
	@Autowired
	private MentorAvailabilityExceptionRepository exceptionRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private EntityManager entityManager;

	private AppUser mentor;
	private MentorAvailabilityRule rule;

	@BeforeEach
	void setUp() {
		mentor = new AppUser();
		mentor.setEmail("horizon-mentor@example.com");
		mentor.setFullName("Horizon Mentor");
		mentor.setRole(UserRole.MENTOR);
		entityManager.persist(mentor);

		rule = new MentorAvailabilityRule();
		rule.setMentor(mentor);
		rule.setDay(DayOfWeek.TUESDAY);
		rule.setStartTime(LocalTime.of(14, 0));
		rule.setEndTime(LocalTime.of(16, 0));
		rule.setSlotMinutes(60);
		rule.setCreatedAt(SAVED_AT);
		entityManager.persist(rule);
		entityManager.flush();
	}

	@Test
	void extendsASavedRuleToEightWeeksAheadOfToday() {
		generatorAt(SAVED_AT).materialise(mentor, rule);
		assertThat(latestStart()).isEqualTo(at(LocalDate.of(2026, 12, 22), LocalTime.of(15, 0)));

		int added = horizonAt(THREE_WEEKS_LATER).extendAll();

		assertThat(added).isEqualTo(6);
		assertThat(latestStart()).isEqualTo(at(LocalDate.of(2027, 1, 12), LocalTime.of(15, 0)));
		assertThat(ruleSlotStarts()).hasSize(22).doesNotHaveDuplicates();
	}

	@Test
	void runningAgainAddsNothing() {
		generatorAt(SAVED_AT).materialise(mentor, rule);
		horizonAt(THREE_WEEKS_LATER).extendAll();

		assertThat(horizonAt(THREE_WEEKS_LATER).extendAll()).isZero();
		assertThat(horizonAt(THREE_WEEKS_LATER.plus(Duration.ofHours(6))).extendAll()).isZero();
		assertThat(ruleSlotStarts()).hasSize(22);
	}

	@Test
	void keepsSlotsTheMentorDeletedDeleted() {
		generatorAt(SAVED_AT).materialise(mentor, rule);
		deleteSlotAt(LocalDate.of(2026, 12, 15), LocalTime.of(14, 0));
		horizonAt(THREE_WEEKS_LATER).extendAll();
		// The last slot of the furthest day the job made: that day still has a slot, so the next run starts after it.
		deleteSlotAt(LocalDate.of(2027, 1, 12), LocalTime.of(15, 0));

		int added = horizonAt(THREE_WEEKS_LATER.plus(Duration.ofDays(7))).extendAll();

		assertThat(added).isEqualTo(2);
		assertThat(ruleSlotStarts())
				.doesNotContain(at(LocalDate.of(2026, 12, 15), LocalTime.of(14, 0)),
						at(LocalDate.of(2027, 1, 12), LocalTime.of(15, 0)))
				.contains(at(LocalDate.of(2027, 1, 12), LocalTime.of(14, 0)),
						at(LocalDate.of(2027, 1, 19), LocalTime.of(15, 0)));
	}

	@Test
	void skipsTheMentorsDaysOff() {
		generatorAt(SAVED_AT).materialise(mentor, rule);
		MentorAvailabilityException dayOff = new MentorAvailabilityException();
		dayOff.setMentor(mentor);
		dayOff.setStartsOn(LocalDate.of(2027, 1, 5));
		dayOff.setEndsOn(LocalDate.of(2027, 1, 5));
		exceptionRepository.saveAndFlush(dayOff);

		horizonAt(THREE_WEEKS_LATER).extendAll();
		horizonAt(THREE_WEEKS_LATER.plus(Duration.ofHours(6))).extendAll();

		assertThat(ruleSlotStarts())
				.doesNotContain(at(LocalDate.of(2027, 1, 5), LocalTime.of(14, 0)))
				.contains(at(LocalDate.of(2027, 1, 12), LocalTime.of(14, 0)));
	}

	@Test
	void leavesASlotAddedByHandAloneInsteadOfDoublingIt() {
		generatorAt(SAVED_AT).materialise(mentor, rule);
		Instant handAdded = at(LocalDate.of(2026, 12, 29), LocalTime.of(14, 0));
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setMentor(mentor);
		slot.setStartsAt(handAdded);
		slot.setDurationMinutes(30);
		slotRepository.saveAndFlush(slot);

		horizonAt(THREE_WEEKS_LATER).extendAll();
		entityManager.flush();

		assertThat(slotRepository.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(mentor.getId(), SAVED_AT))
				.filteredOn(each -> each.getStartsAt().equals(handAdded))
				.singleElement()
				.satisfies(kept -> {
					assertThat(kept.getRule()).isNull();
					assertThat(kept.getDurationMinutes()).isEqualTo(30);
				});
	}

	@Test
	void aRuleWithNoSlotsLeftGrowsOnlyFromWhereItsSaveStopped() {
		int added = horizonAt(THREE_WEEKS_LATER).extendAll();

		assertThat(added).isEqualTo(6);
		assertThat(ruleSlotStarts()).first().isEqualTo(at(LocalDate.of(2026, 12, 29), LocalTime.of(14, 0)));
	}

	@Test
	void aRuleSavedAgainTodayIsNotExtendedYet() {
		ruleRepository.delete(rule);
		MentorAvailabilityRule replaced = new MentorAvailabilityRule();
		replaced.setMentor(mentor);
		replaced.setDay(DayOfWeek.WEDNESDAY);
		replaced.setStartTime(LocalTime.of(10, 0));
		replaced.setEndTime(LocalTime.of(12, 0));
		replaced.setSlotMinutes(60);
		replaced.setCreatedAt(THREE_WEEKS_LATER);
		entityManager.persist(replaced);
		generatorAt(THREE_WEEKS_LATER).materialise(mentor, replaced);
		entityManager.flush();

		assertThat(horizonAt(THREE_WEEKS_LATER.plus(Duration.ofHours(6))).extendAll()).isZero();
	}

	@Test
	void doesNothingWithoutRules() {
		ruleRepository.delete(rule);
		entityManager.flush();

		assertThat(horizonAt(THREE_WEEKS_LATER).extendAll()).isZero();
	}

	@Test
	void aRuleThatFailsRacesOrIsGoneDoesNotStopTheOthers() {
		MentorAvailabilityRuleRepository rules = mock(MentorAvailabilityRuleRepository.class);
		MentorAvailabilitySlotRepository slots = mock(MentorAvailabilitySlotRepository.class);
		AvailabilitySlotGenerator generator = mock(AvailabilitySlotGenerator.class);
		UUID broken = UUID.randomUUID();
		UUID raced = UUID.randomUUID();
		UUID deletedMeanwhile = UUID.randomUUID();
		UUID healthy = UUID.randomUUID();
		MentorAvailabilityRule detached = detachedRule();
		when(rules.findAllIds()).thenReturn(List.of(broken, raced, deletedMeanwhile, healthy));
		when(rules.findLockedById(deletedMeanwhile)).thenReturn(Optional.empty());
		when(rules.findLockedById(broken)).thenThrow(new IllegalStateException("database went away"));
		when(rules.findLockedById(raced)).thenThrow(new DataIntegrityViolationException("uq_mentor_availability_slot"));
		when(rules.findLockedById(healthy)).thenReturn(Optional.of(detached));
		when(slots.findLatestStartByRuleId(healthy)).thenReturn(Optional.empty());
		when(generator.materialise(eq(detached.getMentor()), eq(detached), any(Instant.class), any(Instant.class)))
				.thenReturn(3);

		int added = new MentorAvailabilityHorizonService(rules, slots, generator,
				mock(PlatformTransactionManager.class), Clock.fixed(SAVED_AT, ZoneOffset.UTC)).extendAll();

		assertThat(added).isEqualTo(3);
		verify(generator).materialise(detached.getMentor(), detached, SAVED_AT,
				SAVED_AT.plus(AvailabilitySlotGenerator.HORIZON));
		verifyNoMoreInteractions(generator);
	}

	private static MentorAvailabilityRule detachedRule() {
		AppUser owner = new AppUser();
		owner.setId(UUID.randomUUID());
		MentorAvailabilityRule detached = new MentorAvailabilityRule();
		detached.setMentor(owner);
		detached.setDay(DayOfWeek.TUESDAY);
		detached.setStartTime(LocalTime.of(14, 0));
		detached.setEndTime(LocalTime.of(16, 0));
		detached.setSlotMinutes(60);
		// Saved a horizon ago, so its slots reach exactly to now.
		detached.setCreatedAt(SAVED_AT.minus(AvailabilitySlotGenerator.HORIZON));
		return detached;
	}

	private AvailabilitySlotGenerator generatorAt(Instant now) {
		return new AvailabilitySlotGenerator(slotRepository, exceptionRepository, Clock.fixed(now, ZoneOffset.UTC));
	}

	private MentorAvailabilityHorizonService horizonAt(Instant now) {
		return new MentorAvailabilityHorizonService(ruleRepository, slotRepository, generatorAt(now),
				transactionManager, Clock.fixed(now, ZoneOffset.UTC));
	}

	private void deleteSlotAt(LocalDate day, LocalTime time) {
		slotRepository.delete(slotRepository.findFirstByMentorIdAndStartsAt(mentor.getId(), at(day, time))
				.orElseThrow());
		entityManager.flush();
	}

	private Instant latestStart() {
		entityManager.flush();
		return slotRepository.findLatestStartByRuleId(rule.getId()).orElseThrow();
	}

	private List<Instant> ruleSlotStarts() {
		entityManager.flush();
		return slotRepository.findByRuleIdAndStartsAtAfter(rule.getId(), Instant.EPOCH).stream()
				.map(MentorAvailabilitySlot::getStartsAt)
				.sorted()
				.toList();
	}

	private static Instant at(LocalDate day, LocalTime time) {
		return LocalDateTime.of(day, time).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	}
}
