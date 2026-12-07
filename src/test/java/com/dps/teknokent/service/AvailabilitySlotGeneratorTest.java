package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

/** A Tuesday 14:00-17:00 rule with hour-long slots; Tuesday 1 December 2026 is the first day looked at. */
class AvailabilitySlotGeneratorTest {

	private static final LocalDate TUESDAY = LocalDate.of(2026, 12, 1);

	private final MentorAvailabilitySlotRepository slotRepository = mock(MentorAvailabilitySlotRepository.class);
	private final MentorAvailabilityExceptionRepository exceptionRepository = mock(
			MentorAvailabilityExceptionRepository.class);
	private final AppUser mentor = new AppUser();
	private final MentorAvailabilityRule rule = new MentorAvailabilityRule();

	@BeforeEach
	void setUp() {
		mentor.setId(UUID.randomUUID());
		rule.setMentor(mentor);
		rule.setDay(DayOfWeek.TUESDAY);
		rule.setStartTime(LocalTime.of(14, 0));
		rule.setEndTime(LocalTime.of(17, 0));
		rule.setSlotMinutes(60);
	}

	@Test
	void startsFromTheGivenTimeOnTheRulesOwnDay() {
		List<Instant> made = materialise(at(TUESDAY, 8, 0), at(TUESDAY, 15, 0), at(TUESDAY.plusDays(1), 0, 0));

		assertThat(made).containsExactly(at(TUESDAY, 15, 0), at(TUESDAY, 16, 0));
	}

	@Test
	void keepsTheWholeOfADayThatStartsBeforeTheEnd() {
		List<Instant> made = materialise(at(TUESDAY, 8, 0), at(TUESDAY, 0, 0), at(TUESDAY, 14, 30));

		assertThat(made).containsExactly(at(TUESDAY, 14, 0), at(TUESDAY, 15, 0), at(TUESDAY, 16, 0));
	}

	@Test
	void coversEveryWeekUpToTheEnd() {
		List<Instant> made = materialise(at(TUESDAY, 8, 0), at(TUESDAY, 0, 0), at(TUESDAY.plusWeeks(2), 14, 0));

		assertThat(made).hasSize(6).last().isEqualTo(at(TUESDAY.plusWeeks(1), 16, 0));
	}

	@Test
	void skipsWhatHasStartedAlready() {
		List<Instant> made = materialise(at(TUESDAY, 15, 0), at(TUESDAY, 0, 0), at(TUESDAY.plusDays(1), 0, 0));

		assertThat(made).containsExactly(at(TUESDAY, 16, 0));
	}

	@Test
	void skipsATimeThatAlreadyHasASlot() {
		when(slotRepository.existsByMentorIdAndStartsAt(mentor.getId(), at(TUESDAY, 15, 0))).thenReturn(true);

		List<Instant> made = materialise(at(TUESDAY, 8, 0), at(TUESDAY, 0, 0), at(TUESDAY.plusDays(1), 0, 0));

		assertThat(made).containsExactly(at(TUESDAY, 14, 0), at(TUESDAY, 16, 0));
	}

	@Test
	void skipsTheMentorsDaysOff() {
		when(exceptionRepository.existsByMentorIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(eq(mentor.getId()),
				eq(TUESDAY), eq(TUESDAY))).thenReturn(true);

		List<Instant> made = materialise(at(TUESDAY, 8, 0), at(TUESDAY, 0, 0), at(TUESDAY.plusWeeks(1), 15, 0));

		assertThat(made).containsExactly(at(TUESDAY.plusWeeks(1), 14, 0), at(TUESDAY.plusWeeks(1), 15, 0),
				at(TUESDAY.plusWeeks(1), 16, 0));
	}

	@Test
	void aSaveReachesEightWeeksAhead() {
		AvailabilitySlotGenerator generator = new AvailabilitySlotGenerator(slotRepository, exceptionRepository,
				Clock.fixed(at(TUESDAY, 8, 0), ZoneOffset.UTC));

		assertThat(generator.materialise(mentor, rule)).isEqualTo(8 * 3);
	}

	@SuppressWarnings("unchecked") // the captor of a generic List
	private List<Instant> materialise(Instant now, Instant from, Instant until) {
		AvailabilitySlotGenerator generator = new AvailabilitySlotGenerator(slotRepository, exceptionRepository,
				Clock.fixed(now, ZoneOffset.UTC));
		int count = generator.materialise(mentor, rule, from, until);
		ArgumentCaptor<List<MentorAvailabilitySlot>> saved = ArgumentCaptor.forClass(List.class);
		verify(slotRepository).saveAll(saved.capture());
		List<Instant> starts = new ArrayList<>(saved.getValue().stream().map(MentorAvailabilitySlot::getStartsAt)
				.toList());
		assertThat(starts).hasSize(count);
		assertThat(saved.getValue()).allSatisfy(slot -> assertThat(slot.getRule()).isSameAs(rule));
		return starts;
	}

	private static Instant at(LocalDate day, int hour, int minute) {
		return LocalDateTime.of(day, LocalTime.of(hour, minute)).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	}
}
