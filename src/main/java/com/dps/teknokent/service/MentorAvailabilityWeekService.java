package com.dps.teknokent.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MentorAvailabilityWeekResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityException;
import com.dps.teknokent.entity.MentorAvailabilityWeek;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityWeekRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

import lombok.extern.slf4j.Slf4j;

/**
 * The weekly "are your times still right?" check. On Monday, mentors of startup programs running that week are
 * mailed at 10:00 Istanbul time, and once more from 12:00 if they have neither changed nor confirmed their times
 * since. A mentor whose days off cover the whole week is not asked. The in-app prompt asks the same mentors until
 * they change, confirm or put it away. Nothing here touches the times themselves: ignored, the old ones stay.
 */
@Slf4j
@Service
public class MentorAvailabilityWeekService {

	static final LocalTime FIRST_MAIL_AT = LocalTime.of(10, 0);
	static final LocalTime SECOND_MAIL_AT = LocalTime.of(12, 0);
	/** A first mail sent late, after a restart past 10:00, is not followed by the second one right away. */
	static final Duration SECOND_MAIL_GAP = Duration.ofHours(2);
	/** The availability editor on the mentor's profile page, opened straight away. */
	static final String AVAILABILITY_PATH = "/mentor-profile?availability=edit";
	static final String FIRST_MAIL = "mail.availabilityWeek.first";
	static final String SECOND_MAIL = "mail.availabilityWeek.second";
	private static final DateTimeFormatter MAIL_DAY = DateTimeFormatter.ofPattern("d MMMM yyyy");

	private final MentorAvailabilityWeekRepository weekRepository;
	private final MentorAvailabilityExceptionRepository exceptionRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationMailer mailer;
	private final TransactionTemplate reading;
	private final TransactionTemplate writing;
	private final Clock clock;

	@Autowired
	public MentorAvailabilityWeekService(MentorAvailabilityWeekRepository weekRepository,
			MentorAvailabilityExceptionRepository exceptionRepository, ProgramMentorRepository programMentorRepository,
			AppUserRepository appUserRepository, NotificationMailer mailer,
			PlatformTransactionManager transactionManager) {
		this(weekRepository, exceptionRepository, programMentorRepository, appUserRepository, mailer,
				transactionManager, Clock.systemUTC());
	}

	MentorAvailabilityWeekService(MentorAvailabilityWeekRepository weekRepository,
			MentorAvailabilityExceptionRepository exceptionRepository, ProgramMentorRepository programMentorRepository,
			AppUserRepository appUserRepository, NotificationMailer mailer,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.weekRepository = weekRepository;
		this.exceptionRepository = exceptionRepository;
		this.programMentorRepository = programMentorRepository;
		this.appUserRepository = appUserRepository;
		this.mailer = mailer;
		this.reading = new TransactionTemplate(transactionManager);
		this.reading.setReadOnly(true);
		// New, also when called after the mentor's change commits, which still has that transaction bound.
		this.writing = new TransactionTemplate(transactionManager);
		this.writing.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	/** The Monday of the week {@code day} is in. */
	static LocalDate weekStartOf(LocalDate day) {
		return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
	}

	public MentorAvailabilityWeekResponse current(UUID mentorId) {
		requireMentor(mentorId);
		return currentResponse(mentorId, currentWeekStart());
	}

	/** "My times are still right": counts as this week's update, like a change. */
	public MentorAvailabilityWeekResponse confirm(UUID mentorId) {
		requireMentor(mentorId);
		LocalDate weekStart = currentWeekStart();
		Instant now = clock.instant();
		onWeekRow(mentorId, weekStart, () -> weekRepository.markConfirmed(mentorId, weekStart, now) == 1);
		return currentResponse(mentorId, weekStart);
	}

	/** Puts the prompt away for the rest of the week. It is not an update, so the 12:00 mail still comes. */
	public MentorAvailabilityWeekResponse dismiss(UUID mentorId) {
		requireMentor(mentorId);
		LocalDate weekStart = currentWeekStart();
		Instant now = clock.instant();
		onWeekRow(mentorId, weekStart, () -> weekRepository.markDismissed(mentorId, weekStart, now) == 1);
		return currentResponse(mentorId, weekStart);
	}

	/**
	 * A change to the mentor's rules, days off or slots. It is recorded once the change commits, in its own
	 * transaction, so this bookkeeping can never roll the change itself back.
	 */
	public void markChanged(UUID mentorId) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			recordChange(mentorId);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				recordChange(mentorId);
			}
		});
	}

	private void recordChange(UUID mentorId) {
		LocalDate weekStart = currentWeekStart();
		Instant now = clock.instant();
		try {
			onWeekRow(mentorId, weekStart, () -> weekRepository.markConfirmed(mentorId, weekStart, now) == 1);
		} catch (RuntimeException failure) {
			log.warn("Could not record the availability change of mentor {}", mentorId, failure);
		}
	}

	/**
	 * Sends the Monday mails that are due, each mentor in their own transaction so one failing does not stop the
	 * others. A mail is marked before it is queued and sent after commit, so it goes at most once a week: one that
	 * fails to send is not tried again.
	 */
	public void sendDueMails() {
		Instant now = clock.instant();
		ZonedDateTime local = now.atZone(MeetingSlotTimes.APP_ZONE);
		if (local.getDayOfWeek() != DayOfWeek.MONDAY || local.toLocalTime().isBefore(FIRST_MAIL_AT)) {
			return;
		}
		LocalDate weekStart = local.toLocalDate();
		boolean secondDue = !local.toLocalTime().isBefore(SECOND_MAIL_AT);
		List<UUID> mentorIds = reading.execute(status -> mentorsToAsk(weekStart));
		if (mentorIds == null) {
			return;
		}
		for (UUID mentorId : mentorIds) {
			try {
				onWeekRow(mentorId, weekStart, () -> mailIfDue(mentorId, weekStart, now, secondDue));
			} catch (RuntimeException failure) {
				log.warn("Availability mail failed for mentor {}", mentorId, failure);
			}
		}
	}

	private boolean mailIfDue(UUID mentorId, LocalDate weekStart, Instant now, boolean secondDue) {
		AppUser mentor = appUserRepository.findById(mentorId).orElse(null);
		if (mentor == null) {
			return false;
		}
		String key;
		if (weekRepository.markFirstMailed(mentorId, weekStart, now) == 1) {
			key = FIRST_MAIL;
		} else if (secondDue
				&& weekRepository.markSecondMailed(mentorId, weekStart, now, now.minus(SECOND_MAIL_GAP)) == 1) {
			key = SECOND_MAIL;
		} else {
			return false;
		}
		DateTimeFormatter days = MAIL_DAY.withLocale(mentor.getPreferredLanguage().locale());
		mailer.sendWithButton(mentor, NotificationCategory.MEETING_REMINDER, key, AVAILABILITY_PATH,
				days.format(weekStart), days.format(weekStart.plusDays(6)));
		return true;
	}

	/**
	 * Runs {@code mark} in a new transaction on the mentor's row for the week, made first if missing. When the same
	 * row is being made elsewhere at that moment, the unique key turns this one away and the mark runs again on that
	 * row.
	 */
	private boolean onWeekRow(UUID mentorId, LocalDate weekStart, BooleanSupplier mark) {
		try {
			return markInNewTransaction(mentorId, weekStart, mark);
		} catch (DataIntegrityViolationException raced) {
			return markInNewTransaction(mentorId, weekStart, mark);
		}
	}

	private boolean markInNewTransaction(UUID mentorId, LocalDate weekStart, BooleanSupplier mark) {
		return Boolean.TRUE.equals(writing.execute(status -> {
			if (!weekRepository.existsByMentorIdAndWeekStart(mentorId, weekStart)) {
				weekRepository.saveAndFlush(MentorAvailabilityWeek.create(mentorId, weekStart));
			}
			return mark.getAsBoolean();
		}));
	}

	/** Approved mentors of a startup program running this week, without those off the whole week. */
	private List<UUID> mentorsToAsk(LocalDate weekStart) {
		LocalDate weekEnd = weekStart.plusDays(6);
		List<UUID> inPrograms = programMentorRepository.findMentorIdsInProgramsRunning(ProgramMentorStatus.ACCEPTED,
				ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, weekStart, weekEnd);
		if (inPrograms.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<MentorAvailabilityException>> daysOff = exceptionRepository
				.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(inPrograms, weekEnd, weekStart)
				.stream()
				.collect(Collectors.groupingBy(exception -> exception.getMentor().getId()));
		return appUserRepository.findAllById(inPrograms).stream()
				.filter(user -> user.getStatus() == UserAccountStatus.APPROVED && user.has(UserRole.MENTOR))
				.map(AppUser::getId)
				.filter(id -> !offAllWeek(daysOff.getOrDefault(id, List.of()), weekStart))
				.sorted()
				.toList();
	}

	private boolean isAsked(UUID mentorId, LocalDate weekStart) {
		LocalDate weekEnd = weekStart.plusDays(6);
		return programMentorRepository.isMentorInProgramRunning(mentorId, ProgramMentorStatus.ACCEPTED,
				ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, weekStart, weekEnd)
				&& !offAllWeek(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(
						List.of(mentorId), weekEnd, weekStart), weekStart);
	}

	/** Whether the days off, possibly several back to back, cover every day from Monday to Sunday. */
	static boolean offAllWeek(Collection<MentorAvailabilityException> daysOff, LocalDate weekStart) {
		return weekStart.datesUntil(weekStart.plusDays(7)).allMatch(day -> daysOff.stream()
				.anyMatch(off -> !off.getStartsOn().isAfter(day) && !off.getEndsOn().isBefore(day)));
	}

	private MentorAvailabilityWeekResponse response(UUID mentorId, LocalDate weekStart,
			@Nullable MentorAvailabilityWeek week) {
		Instant confirmedAt = week == null ? null : week.getConfirmedAt();
		Instant dismissedAt = week == null ? null : week.getDismissedAt();
		boolean promptDue = confirmedAt == null && dismissedAt == null && isAsked(mentorId, weekStart);
		return new MentorAvailabilityWeekResponse(weekStart, weekStart.plusDays(6), confirmedAt, dismissedAt,
				promptDue);
	}

	private MentorAvailabilityWeekResponse currentResponse(UUID mentorId, LocalDate weekStart) {
		return Objects.requireNonNull(reading.execute(status -> response(mentorId, weekStart,
				weekRepository.findByMentorIdAndWeekStart(mentorId, weekStart).orElse(null))));
	}

	private LocalDate currentWeekStart() {
		return weekStartOf(LocalDate.now(clock.withZone(MeetingSlotTimes.APP_ZONE)));
	}

	private void requireMentor(UUID mentorId) {
		AppUser user = appUserRepository.findById(mentorId).orElse(null);
		if (user == null || !user.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("User is not a mentor: " + mentorId);
		}
	}
}
