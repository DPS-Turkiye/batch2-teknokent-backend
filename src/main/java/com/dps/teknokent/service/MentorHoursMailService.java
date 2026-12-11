package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.Edition;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.TimeRanges;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorHoursAnnouncement;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorHoursAnnouncementRepository;
import com.dps.teknokent.repository.MentorSlotTime;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

/**
 * Tells a mentor's program that they opened new mentoring hours (Trello #97). One edit in the app is several saves,
 * so the mail waits until the mentor has left their hours alone for a while, and goes out at most once a day; what
 * was added in between is in the next one.
 *
 * <p>
 * New is what nobody could have seen yet. The first change after a quiet spell notes the times that were open before
 * it, so the hours a mentor already had when this was turned on are never news, and neither are a removed time that
 * comes back or a save that changes nothing. What is sent is read again at that moment: removed, booked and too close
 * times are left out.
 *
 * <p>
 * The change is settled before its mails leave (they go after the commit), so a failure in between loses mails and
 * never repeats them.
 */
@Slf4j
@Service
public class MentorHoursMailService {

	static final Duration QUIET = Duration.ofMinutes(15);
	static final Duration BETWEEN_MAILS = Duration.ofHours(24);
	/** A change that waited longer (the job was off or down) is old news and is settled without a mail. */
	static final Duration TOO_OLD = Duration.ofDays(2);
	/**
	 * How far ahead a weekly rule's times are announced. {@link MentorAvailabilityHorizonService} keeps adding weeks at
	 * the far end, and so does every save; staying well short of that end keeps those weeks from looking new.
	 */
	static final Duration WEEKLY_REACH = AvailabilitySlotGenerator.HORIZON.minusDays(14);
	static final int MAX_DAYS = 8;
	static final String MAIL = "mail.newHours";
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);

	private final MentorHoursAnnouncementRepository announcementRepository;
	private final MentorAvailabilitySlotRepository slotRepository;
	private final AppUserRepository appUserRepository;
	private final MentorHoursAudience audience;
	private final MentorCalendarGuard mentorCalendar;
	private final NotificationMailer mailer;
	private final boolean enabled;
	private final TransactionTemplate reading;
	private final TransactionTemplate writing;
	private final Clock clock;

	@Autowired
	public MentorHoursMailService(MentorHoursAnnouncementRepository announcementRepository,
			MentorAvailabilitySlotRepository slotRepository, AppUserRepository appUserRepository,
			MentorHoursAudience audience, MentorCalendarGuard mentorCalendar, NotificationMailer mailer,
			EditionService editionService, @Value("${app.mail.new-hours.enabled:false}") boolean enabled,
			PlatformTransactionManager transactionManager) {
		this(announcementRepository, slotRepository, appUserRepository, audience, mentorCalendar, mailer,
				editionService, enabled, transactionManager, Clock.systemUTC());
	}

	MentorHoursMailService(MentorHoursAnnouncementRepository announcementRepository,
			MentorAvailabilitySlotRepository slotRepository, AppUserRepository appUserRepository,
			MentorHoursAudience audience, MentorCalendarGuard mentorCalendar, NotificationMailer mailer,
			EditionService editionService, boolean enabled, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.announcementRepository = announcementRepository;
		this.slotRepository = slotRepository;
		this.appUserRepository = appUserRepository;
		this.audience = audience;
		this.mentorCalendar = mentorCalendar;
		this.mailer = mailer;
		// Startup programs are Teknokent's; the ODTÜ edition never sends this, whatever its settings say.
		this.enabled = enabled && editionService.current() == Edition.TEKNOKENT;
		this.reading = new TransactionTemplate(transactionManager);
		this.reading.setReadOnly(true);
		// New, also when called after the mentor's change commits, which still has that transaction bound.
		this.writing = new TransactionTemplate(transactionManager);
		this.writing.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	/**
	 * Called in the transaction that changes the mentor's hours, before anything is changed. Only the first call in a
	 * transaction counts. It is recorded once the change commits, so this bookkeeping can never roll the change back.
	 */
	public void beforeChange(UUID mentorId) {
		if (!enabled || !TransactionSynchronizationManager.isSynchronizationActive() || isNoted(mentorId)) {
			return;
		}
		TimeRanges before = allOf(slotRepository.findTimes(mentorId, clock.instant()));
		TransactionSynchronizationManager.registerSynchronization(new HoursChange(mentorId, before));
	}

	private final class HoursChange implements TransactionSynchronization {

		private final UUID mentorId;
		private final TimeRanges before;

		private HoursChange(UUID mentorId, TimeRanges before) {
			this.mentorId = mentorId;
			this.before = before;
		}

		@Override
		public void afterCommit() {
			recordChange(mentorId, before);
		}
	}

	private static boolean isNoted(UUID mentorId) {
		return TransactionSynchronizationManager.getSynchronizations().stream()
				.anyMatch(noted -> noted instanceof HoursChange change && change.mentorId.equals(mentorId));
	}

	private void recordChange(UUID mentorId, TimeRanges before) {
		Instant now = clock.instant();
		try {
			try {
				writing.executeWithoutResult(status -> noteChange(mentorId, before, now));
			} catch (DataIntegrityViolationException raced) {
				// The mentor's first row was being made by another save at that moment; now it is there to update.
				writing.executeWithoutResult(status -> noteChange(mentorId, before, now));
			}
		} catch (RuntimeException failure) {
			log.warn("Could not record that mentor {} changed their hours", mentorId, failure);
		}
	}

	private void noteChange(UUID mentorId, TimeRanges before, Instant now) {
		MentorHoursAnnouncement announcement = announcementRepository.findLockedByMentorId(mentorId)
				.orElseGet(() -> MentorHoursAnnouncement.create(mentorId));
		Instant waitingSince = announcement.getChangedAt();
		if (waitingSince == null || isTooOld(waitingSince, now)) {
			announcement.know(announcement.known().plus(before).endingAfter(now));
		}
		announcement.setChangedAt(now);
		announcementRepository.saveAndFlush(announcement);
	}

	/** Settles the changes that are due, each mentor in their own transaction so one failing does not stop the rest. */
	public void sendDueMails() {
		if (!enabled) {
			return;
		}
		Instant now = clock.instant();
		List<UUID> mentorIds = reading.execute(
				status -> announcementRepository.findDueMentorIds(now.minus(QUIET), now.minus(BETWEEN_MAILS)));
		for (UUID mentorId : mentorIds == null ? List.<UUID>of() : mentorIds) {
			try {
				writing.executeWithoutResult(status -> settle(mentorId, now));
			} catch (RuntimeException failure) {
				log.warn("New hours mail failed for mentor {}", mentorId, failure);
			}
		}
	}

	private void settle(UUID mentorId, Instant now) {
		MentorHoursAnnouncement announcement = announcementRepository.findLockedByMentorId(mentorId).orElse(null);
		Instant changedAt = announcement == null ? null : announcement.getChangedAt();
		// Read again under the lock: another instance may have settled it, or the mentor is editing again.
		if (announcement == null || changedAt == null || !isDue(changedAt, announcement.getMailedAt(), now)) {
			return;
		}
		List<MentorSlotTime> open = slotRepository.findTimes(mentorId, now);
		TimeRanges added = isTooOld(changedAt, now)
				? TimeRanges.NONE
				: newTimes(mentorId, open, announcement.known(), now);
		announcement.know(announcement.known().plus(allOf(open)).endingAfter(now));
		announcement.setChangedAt(null);
		if (!added.isEmpty() && mail(mentorId, added, now)) {
			announcement.setMailedAt(now);
		}
	}

	private static boolean isDue(Instant changedAt, @Nullable Instant mailedAt, Instant now) {
		return !changedAt.isAfter(now.minus(QUIET))
				&& (mailedAt == null || !mailedAt.isAfter(now.minus(BETWEEN_MAILS)));
	}

	private static boolean isTooOld(Instant changedAt, Instant now) {
		return changedAt.isBefore(now.minus(TOO_OLD));
	}

	private static TimeRanges allOf(List<MentorSlotTime> slots) {
		return TimeRanges.of(slots.stream().map(MentorHoursMailService::rangeOf).toList());
	}

	private static TimeRanges.Range rangeOf(MentorSlotTime slot) {
		return TimeRanges.Range.of(slot.getStartsAt(), slot.getDurationMinutes());
	}

	/**
	 * The open times a mentee can still book and has not heard of. A slot that starts inside a known stretch is not
	 * new: the mentor only cut the same hours differently.
	 */
	private TimeRanges newTimes(UUID mentorId, List<MentorSlotTime> open, TimeRanges known, Instant now) {
		Instant earliest = now.plus(MeetingSlotTimes.MIN_BOOKING_LEAD);
		Instant weeklyUntil = now.plus(WEEKLY_REACH);
		List<MentorSlotTime> candidates = open.stream()
				.filter(slot -> !slot.getStartsAt().isBefore(earliest))
				.filter(slot -> slot.getRuleId() == null || slot.getStartsAt().isBefore(weeklyUntil))
				.filter(slot -> !known.contains(slot.getStartsAt()))
				.toList();
		if (candidates.isEmpty()) {
			return TimeRanges.NONE;
		}
		MentorCalendarGuard.Calendar calendar = mentorCalendar.calendarOf(mentorId,
				candidates.getFirst().getStartsAt(), rangeOf(candidates.getLast()).end());
		return allOf(candidates.stream()
				.filter(slot -> calendar.isFree(slot.getStartsAt(), slot.getDurationMinutes()))
				.toList());
	}

	/** Hands a mail per reader to the mail queue, to leave after the commit; false when there is nobody to tell. */
	private boolean mail(UUID mentorId, TimeRanges added, Instant now) {
		AppUser mentor = appUserRepository.findById(mentorId).orElse(null);
		if (mentor == null) {
			return false;
		}
		List<AppUser> readers = audience.of(mentor, LocalDate.ofInstant(now, MeetingSlotTimes.APP_ZONE));
		for (AppUser reader : readers) {
			mailer.sendWithButton(reader, NotificationCategory.MEETING_REMINDER, MAIL, "/mentors/" + mentorId,
					mentor.getFullName(), lines(added, reader.getPreferredLanguage()));
		}
		return !readers.isEmpty();
	}

	/** A line per day, "15 Aralık Salı: 14:00–17:00, 19:00–20:00"; after {@link #MAX_DAYS} only how many more. */
	static String lines(TimeRanges times, AppLanguage language) {
		Map<LocalDate, List<TimeRanges.Range>> byDay = times.list().stream().collect(Collectors.groupingBy(
				range -> LocalDate.ofInstant(range.start(), MeetingSlotTimes.APP_ZONE), TreeMap::new,
				Collectors.toList()));
		// A single day left over is shown rather than counted.
		int shownDays = byDay.size() == MAX_DAYS + 1 ? byDay.size() : MAX_DAYS;
		String shown = byDay.entrySet().stream()
				.limit(shownDays)
				.map(day -> MeetingSlotTimes.formatDayForPeople(day.getKey(), language) + ": " + day.getValue().stream()
						.map(range -> TIME.format(range.start()) + "–" + TIME.format(range.end()))
						.collect(Collectors.joining(", ")))
				.collect(Collectors.joining("\n"));
		int more = byDay.size() - shownDays;
		return more > 0 ? shown + "\n" + Texts.get(language, MAIL + ".more", more) : shown;
	}
}
