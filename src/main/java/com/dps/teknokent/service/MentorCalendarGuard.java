package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * A mentor holds one planned meeting at a time. The copies of one session (what one creator planned for one start,
 * for several teams or mentors) count as one meeting, as in {@link MeetingPreviewService} and {@link MeetingRooms};
 * a cancelled meeting holds nothing.
 * <p>
 * Runs in the caller's transaction and has none of its own: a refusal must not mark that transaction for rollback,
 * since a session's copies are skipped on a refusal while the rest is saved. A lock is taken before the bot
 * capacity's lock ({@link TranscriptBotCapacityService}), never after it.
 */
@Service
@RequiredArgsConstructor
public class MentorCalendarGuard {

	/** Longest meeting looked back for when checking what is still running at a start. */
	private static final Duration LONGEST_MEETING = Duration.ofDays(1);

	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;

	/** Refuses to save a planned meeting at a time its mentor already has taken. */
	public void requireFree(Meeting meeting) {
		requireFree(meeting, meeting.getScheduledAt(), meeting.getDurationMinutes());
	}

	/**
	 * The same, for a meeting about to move to {@code start}. The mentor's row stays locked until the transaction
	 * ends, so a second booking for the same mentor waits until this one is saved, and then sees it.
	 */
	public void requireFree(Meeting meeting, @Nullable Instant start, @Nullable Integer durationMinutes) {
		AppUser mentor = meeting.getMentor();
		if (mentor == null || start == null || meeting.getStatus() != MeetingStatus.SCHEDULED) {
			return;
		}
		appUserRepository.findByIdForUpdate(mentor.getId());
		refuseIfTaken(mentor.getId(), meeting, start, durationMinutes);
	}

	/**
	 * A proposed time, checked before anyone is asked; nothing is locked, since nothing is booked yet. The confirm
	 * books through {@link #requireFree(Meeting, Instant, Integer)} and checks again.
	 */
	public void requireFreeToPropose(AppUser mentor, @Nullable Meeting moving, Instant start,
			@Nullable Integer durationMinutes) {
		refuseIfTaken(mentor.getId(), moving, start, durationMinutes);
	}

	/**
	 * Locks several mentors' rows in one order, so two sessions copied to each other's mentors at the same moment
	 * wait for each other instead of each holding one mentor and waiting for the other.
	 */
	public void lockMentors(Collection<UUID> mentorIds) {
		mentorIds.stream().distinct().sorted().forEach(appUserRepository::findByIdForUpdate);
	}

	/** The mentor's planned meetings around [from, to), read once to check many times; nothing is locked. */
	public Calendar calendarOf(UUID mentorId, Instant from, Instant to) {
		return new Calendar(meetingRepository.findByMentorIdInAndStatusAndScheduledAtBetween(List.of(mentorId),
				MeetingStatus.SCHEDULED, from.minus(LONGEST_MEETING), to));
	}

	public boolean isFree(UUID mentorId, Instant start, @Nullable Integer durationMinutes) {
		Instant end = end(start, durationMinutes);
		return calendarOf(mentorId, start, end).isFree(start, durationMinutes);
	}

	private void refuseIfTaken(UUID mentorId, @Nullable Meeting meeting, Instant start,
			@Nullable Integer durationMinutes) {
		Instant end = end(start, durationMinutes);
		if (calendarOf(mentorId, start, end).clashes(meeting, start, end)) {
			throw new ConflictException(Texts.forRequest("error.mentorAlreadyBooked"));
		}
	}

	private static Instant end(Instant start, @Nullable Integer durationMinutes) {
		return start.plus(Duration.ofMinutes(
				durationMinutes == null ? TranscriptBotConstants.DEFAULT_DURATION_MINUTES : durationMinutes));
	}

	/** A mentor's planned meetings, as read by {@link #calendarOf}. */
	public static final class Calendar {

		private final List<Meeting> planned;

		Calendar(List<Meeting> planned) {
			this.planned = planned;
		}

		public boolean isFree(Instant start, @Nullable Integer durationMinutes) {
			return !clashes(null, start, end(start, durationMinutes));
		}

		/** Whether [start, end) overlaps a planned meeting outside {@code meeting}'s own session. */
		boolean clashes(@Nullable Meeting meeting, Instant start, Instant end) {
			return planned.stream()
					.filter(other -> other.getScheduledAt().isBefore(end)
							&& TranscriptBotCapacityService.endOf(other).isAfter(start))
					.anyMatch(other -> meeting == null
							|| !(isSelf(other, meeting) || sameSession(other, meeting, start)));
		}

		private static boolean isSelf(Meeting other, Meeting meeting) {
			return meeting.getId() != null && meeting.getId().equals(other.getId());
		}

		// Adding a team or a mentor to a session its creator already planned is not a second booking.
		private static boolean sameSession(Meeting other, Meeting meeting, Instant start) {
			AppUser creator = meeting.getCreatedBy();
			return creator != null && other.getCreatedBy() != null
					&& Objects.equals(creator.getId(), other.getCreatedBy().getId())
					&& start.equals(other.getScheduledAt());
		}
	}
}
