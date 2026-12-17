package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingCapPeriod;
import com.dps.teknokent.domain.MentorRequestBlock;
import com.dps.teknokent.dto.requests.UpdateMentorMeetingCapRequest;
import com.dps.teknokent.dto.responses.MeetingsFullResponse;
import com.dps.teknokent.dto.responses.MentorMeetingCapResponse;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

/**
 * A mentor's cap on meetings: at most so many each week or month, in Turkey's calendar. Every meeting with the
 * mentor that is not cancelled counts, whoever planned it and whichever startup it is with; the copies of one session
 * count once. This is the one place that counts them.
 * <p>
 * A full period is closed to startups: its open times are not offered, and a request or a booking for a time in it is
 * refused. A coordinator is only warned, and plans as before; so does the mentor.
 */
@Service
public class MentorMeetingCapService {

	/** How far ahead the first day with room is looked for, in periods, when the mentor has no open time with room. */
	private static final int PERIODS_LOOKED_AHEAD = 12;

	private final MentorProfileRepository mentorProfileRepository;
	private final MeetingRepository meetingRepository;
	private final MentorAvailabilitySlotRepository slotRepository;
	private final MentorCalendarGuard mentorCalendar;
	private final Clock clock;

	@Autowired
	public MentorMeetingCapService(MentorProfileRepository mentorProfileRepository,
			MeetingRepository meetingRepository, MentorAvailabilitySlotRepository slotRepository,
			MentorCalendarGuard mentorCalendar) {
		this(mentorProfileRepository, meetingRepository, slotRepository, mentorCalendar, Clock.systemUTC());
	}

	MentorMeetingCapService(MentorProfileRepository mentorProfileRepository, MeetingRepository meetingRepository,
			MentorAvailabilitySlotRepository slotRepository, MentorCalendarGuard mentorCalendar, Clock clock) {
		this.mentorProfileRepository = mentorProfileRepository;
		this.meetingRepository = meetingRepository;
		this.slotRepository = slotRepository;
		this.mentorCalendar = mentorCalendar;
		this.clock = clock;
	}

	/** At most {@code limit} meetings each {@code period}. */
	record Cap(int limit, MeetingCapPeriod period) {
	}

	@Transactional(readOnly = true)
	public MentorMeetingCapResponse find(UUID mentorId) {
		return toResponse(requireProfile(mentorId));
	}

	/** Sets or clears the mentor's cap. Meetings already planned stay, even when the period is now over the cap. */
	@Transactional
	public MentorMeetingCapResponse update(UUID mentorId, UpdateMentorMeetingCapRequest request) {
		MentorProfile profile = requireProfile(mentorId);
		profile.setMeetingCap(request.limit());
		profile.setMeetingCapPeriod(request.period());
		return toResponse(mentorProfileRepository.save(profile));
	}

	/** The mentors whose current week or month is full, with that period; for coordinators, who are only warned. */
	@Transactional(readOnly = true)
	public Map<UUID, MeetingCapPeriod> fullNow(Collection<UUID> mentorIds) {
		Map<UUID, MeetingCapPeriod> full = new HashMap<>();
		fullCaps(mentorIds).forEach((mentorId, cap) -> full.put(mentorId, cap.period()));
		return full;
	}

	/**
	 * {@link #fullNow}, with the first day a startup can meet each of those mentors again. That day takes a few reads
	 * for each full mentor; the mentors with room, usually nearly all of a list, take none.
	 */
	@Transactional(readOnly = true)
	public Map<UUID, MeetingsFullResponse> fullNowForStartups(Collection<UUID> mentorIds) {
		Map<UUID, MeetingsFullResponse> result = new HashMap<>();
		fullCaps(mentorIds).forEach((mentorId, cap) -> result.put(mentorId,
				new MeetingsFullResponse(cap.period(), firstOpen(mentorId, cap))));
		return result;
	}

	/** The caps of the mentors whose current period already holds as many meetings as the cap. */
	private Map<UUID, Cap> fullCaps(Collection<UUID> mentorIds) {
		LocalDate today = today();
		Map<MeetingCapPeriod, Map<UUID, Cap>> byPeriod = new EnumMap<>(MeetingCapPeriod.class);
		caps(mentorIds).forEach((mentorId, cap) -> byPeriod.computeIfAbsent(cap.period(), key -> new HashMap<>())
				.put(mentorId, cap));
		Map<UUID, Cap> full = new HashMap<>();
		byPeriod.forEach((period, group) -> {
			LocalDate start = period.startOf(today);
			Map<UUID, Map<LocalDate, Integer>> counts = counts(group.keySet(), period, start, period.next(start));
			group.forEach((mentorId, cap) -> {
				if (counts.getOrDefault(mentorId, Map.of()).getOrDefault(start, 0) >= cap.limit()) {
					full.put(mentorId, cap);
				}
			});
		});
		return full;
	}

	/** The mentor's slots whose week or month still has room, in their order. */
	@Transactional(readOnly = true)
	public <T> List<T> withRoom(UUID mentorId, List<T> slots, Function<T, Instant> startOf) {
		Optional<Cap> cap = Optional.ofNullable(caps(List.of(mentorId)).get(mentorId));
		if (cap.isEmpty() || slots.isEmpty()) {
			return slots;
		}
		Set<LocalDate> full = fullPeriods(mentorId, cap.get(), slots.stream().map(startOf).toList());
		return slots.stream()
				.filter(slot -> !full.contains(periodOf(startOf.apply(slot), cap.get().period())))
				.toList();
	}

	/**
	 * Refuses, with {@link MentorRequestBlock#MEETING_CAP}, when one of {@code starts} falls in a week or month that
	 * already holds as many meetings as the mentor's cap. A booking checks this after locking the mentor's row (see
	 * {@link MentorCalendarGuard#requireFree}), so two bookings of the last place do not both pass.
	 */
	// No transaction of its own: a refusal must not mark the caller's for rollback (see MentorCalendarGuard).
	public void requireRoom(UUID mentorId, Collection<Instant> starts) {
		Cap cap = caps(List.of(mentorId)).get(mentorId);
		if (cap == null || starts.isEmpty()) {
			return;
		}
		Set<LocalDate> full = fullPeriods(mentorId, cap, starts);
		if (starts.stream().anyMatch(start -> full.contains(periodOf(start, cap.period())))) {
			MentorRequestBlock block = MentorRequestBlock.MEETING_CAP;
			throw new ConflictException(Texts.forRequest(block.messageKey()), block.errorCode());
		}
	}

	private MentorMeetingCapResponse toResponse(MentorProfile profile) {
		Cap cap = capOf(profile);
		if (cap == null) {
			return new MentorMeetingCapResponse(null, null, 0);
		}
		LocalDate start = cap.period().startOf(today());
		int used = counts(List.of(profile.getId()), cap.period(), start, cap.period().next(start))
				.getOrDefault(profile.getId(), Map.of())
				.getOrDefault(start, 0);
		return new MentorMeetingCapResponse(cap.limit(), cap.period(), used);
	}

	/**
	 * The day of the mentor's first open time, bookable and free, in a period with room; else the first day of the
	 * first period with room after this one.
	 */
	private @Nullable LocalDate firstOpen(UUID mentorId, Cap cap) {
		LocalDate current = cap.period().startOf(today());
		LocalDate horizon = lookAhead(current, cap.period());
		Map<LocalDate, Integer> counts = counts(List.of(mentorId), cap.period(), current, horizon)
				.getOrDefault(mentorId, Map.of());
		Set<LocalDate> full = counts.entrySet().stream()
				.filter(entry -> entry.getValue() >= cap.limit())
				.map(Map.Entry::getKey)
				.collect(Collectors.toSet());

		// Only up to the horizon: past it nothing was counted, so a slot there could be in a full period.
		List<MentorAvailabilitySlot> slots = slotRepository
				.findByMentorIdAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(mentorId,
						clock.instant().plus(MeetingSlotTimes.MIN_BOOKING_LEAD), startOfDay(horizon));
		if (!slots.isEmpty()) {
			MentorAvailabilitySlot last = slots.getLast();
			MentorCalendarGuard.Calendar calendar = mentorCalendar.calendarOf(mentorId,
					slots.getFirst().getStartsAt(),
					last.getStartsAt().plus(Duration.ofMinutes(last.getDurationMinutes())));
			Optional<LocalDate> slotDay = slots.stream()
					.filter(slot -> !full.contains(periodOf(slot.getStartsAt(), cap.period())))
					.filter(slot -> calendar.isFree(slot.getStartsAt(), slot.getDurationMinutes()))
					.map(slot -> slot.getStartsAt().atZone(MeetingSlotTimes.APP_ZONE).toLocalDate())
					.findFirst();
			if (slotDay.isPresent()) {
				return slotDay.get();
			}
		}
		for (LocalDate period = cap.period().next(current); period.isBefore(horizon); period = cap.period()
				.next(period)) {
			if (!full.contains(period)) {
				return period;
			}
		}
		return null;
	}

	private static LocalDate lookAhead(LocalDate current, MeetingCapPeriod period) {
		LocalDate horizon = current;
		for (int i = 0; i < PERIODS_LOOKED_AHEAD; i++) {
			horizon = period.next(horizon);
		}
		return horizon;
	}

	/** The first days of the periods around {@code starts} that are full. */
	private Set<LocalDate> fullPeriods(UUID mentorId, Cap cap, Collection<Instant> starts) {
		Set<LocalDate> periods = new HashSet<>();
		starts.forEach(start -> periods.add(periodOf(start, cap.period())));
		LocalDate from = periods.stream().min(LocalDate::compareTo).orElseThrow();
		LocalDate to = cap.period().next(periods.stream().max(LocalDate::compareTo).orElseThrow());
		return counts(List.of(mentorId), cap.period(), from, to).getOrDefault(mentorId, Map.of()).entrySet()
				.stream()
				.filter(entry -> entry.getValue() >= cap.limit())
				.map(Map.Entry::getKey)
				.collect(Collectors.toSet());
	}

	/** Per mentor, per first day of a period in [from, to), the meetings it holds. */
	private Map<UUID, Map<LocalDate, Integer>> counts(Collection<UUID> mentorIds, MeetingCapPeriod period,
			LocalDate from, LocalDate to) {
		Map<UUID, Map<LocalDate, Integer>> counts = new HashMap<>();
		meetingRepository.findMentorStarts(mentorIds, startOfDay(from), startOfDay(to)).forEach(
				start -> counts.computeIfAbsent(start.getMentorId(), key -> new HashMap<>())
						.merge(periodOf(start.getScheduledAt(), period), 1, Integer::sum));
		return counts;
	}

	private Map<UUID, Cap> caps(Collection<UUID> mentorIds) {
		if (mentorIds.isEmpty()) {
			return Map.of();
		}
		Map<UUID, Cap> caps = new HashMap<>();
		for (MentorProfile profile : mentorProfileRepository.findAllById(mentorIds)) {
			Cap cap = capOf(profile);
			if (cap != null) {
				caps.put(profile.getId(), cap);
			}
		}
		return caps;
	}

	private static @Nullable Cap capOf(MentorProfile profile) {
		Integer limit = profile.getMeetingCap();
		MeetingCapPeriod period = profile.getMeetingCapPeriod();
		return limit == null || period == null ? null : new Cap(limit, period);
	}

	private MentorProfile requireProfile(UUID mentorId) {
		return mentorProfileRepository.findOneById(mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor profile not found: " + mentorId));
	}

	private LocalDate today() {
		return LocalDate.now(clock.withZone(MeetingSlotTimes.APP_ZONE));
	}

	private static LocalDate periodOf(Instant instant, MeetingCapPeriod period) {
		return period.startOf(instant.atZone(MeetingSlotTimes.APP_ZONE).toLocalDate());
	}

	private static Instant startOfDay(LocalDate day) {
		return day.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
	}
}
