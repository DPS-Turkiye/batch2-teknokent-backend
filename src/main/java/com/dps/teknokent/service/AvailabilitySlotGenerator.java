package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

/**
 * Turns a weekly rule into concrete slots. Rules are weekly and local ("Salı 14:00-17:00"), but a bookable slot is
 * an instant, so a rule is materialised over a rolling horizon: when the mentor saves it, and every night after by
 * {@link MentorAvailabilityHorizonService}.
 */
@Component
public class AvailabilitySlotGenerator {

	/** How far ahead a rule's slots reach. */
	static final Duration HORIZON = Duration.ofDays(7L * 8);

	private final MentorAvailabilitySlotRepository slotRepository;
	private final MentorAvailabilityExceptionRepository exceptionRepository;
	private final Clock clock;

	@Autowired
	public AvailabilitySlotGenerator(MentorAvailabilitySlotRepository slotRepository,
			MentorAvailabilityExceptionRepository exceptionRepository) {
		this(slotRepository, exceptionRepository, Clock.systemUTC());
	}

	AvailabilitySlotGenerator(MentorAvailabilitySlotRepository slotRepository,
			MentorAvailabilityExceptionRepository exceptionRepository, Clock clock) {
		this.slotRepository = slotRepository;
		this.exceptionRepository = exceptionRepository;
		this.clock = clock;
	}

	/** The rule's slots from now to the horizon. */
	public int materialise(AppUser mentor, MentorAvailabilityRule rule) {
		Instant now = clock.instant();
		return materialise(mentor, rule, now, now.plus(HORIZON));
	}

	/**
	 * Adds the rule's slots that start at or after {@code from}, on the days whose first slot starts before
	 * {@code until}. Past times, the mentor's days off and times that already have a slot (one added by hand, or a
	 * booked one kept from an earlier rule) are skipped, so running it twice adds nothing.
	 *
	 * @return how many slots were added
	 */
	public int materialise(AppUser mentor, MentorAvailabilityRule rule, Instant from, Instant until) {
		Instant now = clock.instant();
		ZonedDateTime cursor = from.atZone(MeetingSlotTimes.APP_ZONE)
				.with(TemporalAdjusters.nextOrSame(rule.day()))
				.with(rule.getStartTime());

		List<MentorAvailabilitySlot> created = new ArrayList<>();
		while (cursor.toInstant().isBefore(until)) {
			boolean dayOff = isExcluded(mentor.getId(), cursor.toLocalDate());
			ZonedDateTime dayEnd = cursor.with(rule.getEndTime());
			for (ZonedDateTime at = cursor; !dayOff && !at.plusMinutes(rule.getSlotMinutes()).isAfter(dayEnd); at = at
					.plusMinutes(rule.getSlotMinutes())) {
				Instant startsAt = at.toInstant();
				if (startsAt.isBefore(from) || !startsAt.isAfter(now)
						|| slotRepository.existsByMentorIdAndStartsAt(mentor.getId(), startsAt)) {
					continue;
				}
				MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
				slot.setMentor(mentor);
				slot.setStartsAt(startsAt);
				slot.setDurationMinutes(rule.getSlotMinutes());
				slot.setRule(rule);
				slot.setCreatedAt(now);
				created.add(slot);
			}
			cursor = cursor.plusWeeks(1);
		}
		slotRepository.saveAll(created);
		return created.size();
	}

	boolean isExcluded(UUID mentorId, LocalDate day) {
		return exceptionRepository.existsByMentorIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(mentorId, day,
				day);
	}
}
