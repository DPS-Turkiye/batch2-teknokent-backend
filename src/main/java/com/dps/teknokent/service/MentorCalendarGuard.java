package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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
 * for several teams or mentors) count as one meeting, as in {@link MeetingPreviewService}; a cancelled meeting holds
 * nothing.
 */
@Service
@RequiredArgsConstructor
public class MentorCalendarGuard {

	/** Longest meeting looked back for when checking what is still running at a start. */
	private static final Duration LONGEST_MEETING = Duration.ofDays(1);

	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;

	/** Refuses to save a planned meeting at a time its mentor already has taken. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireFree(Meeting meeting) {
		requireFree(meeting, meeting.getScheduledAt(), meeting.getDurationMinutes());
	}

	/**
	 * The same, for a meeting about to move to {@code start}. The mentor's row stays locked until the transaction
	 * ends, so a second booking for the same mentor waits until this one is saved, and then sees it.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireFree(Meeting meeting, @Nullable Instant start, @Nullable Integer durationMinutes) {
		AppUser mentor = meeting.getMentor();
		if (mentor == null || start == null || meeting.getStatus() != MeetingStatus.SCHEDULED) {
			return;
		}
		appUserRepository.findByIdForUpdate(mentor.getId());
		firstClash(mentor.getId(), meeting, start, durationMinutes).ifPresent(MentorCalendarGuard::refuse);
	}

	/** The same, for a meeting not created yet, such as a proposed time waiting for answers. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireFree(AppUser mentor, Instant start, @Nullable Integer durationMinutes) {
		appUserRepository.findByIdForUpdate(mentor.getId());
		firstClash(mentor.getId(), null, start, durationMinutes).ifPresent(MentorCalendarGuard::refuse);
	}

	/** Whether the mentor has nothing planned during the time; only a look, nothing is locked. */
	@Transactional(readOnly = true)
	public boolean isFree(UUID mentorId, Instant start, @Nullable Integer durationMinutes) {
		return firstClash(mentorId, null, start, durationMinutes).isEmpty();
	}

	/** The start of the earliest planned meeting overlapping the time, leaving out {@code meeting}'s own session. */
	private Optional<Instant> firstClash(UUID mentorId, @Nullable Meeting meeting, Instant start,
			@Nullable Integer durationMinutes) {
		Instant end = start.plus(Duration.ofMinutes(
				durationMinutes == null ? TranscriptBotConstants.DEFAULT_DURATION_MINUTES : durationMinutes));
		return meetingRepository.findByMentorIdInAndStatusAndScheduledAtBetween(List.of(mentorId),
				MeetingStatus.SCHEDULED, start.minus(LONGEST_MEETING), end).stream()
				.filter(other -> other.getScheduledAt().isBefore(end)
						&& TranscriptBotCapacityService.endOf(other).isAfter(start))
				.filter(other -> meeting == null || !(isSelf(other, meeting) || sameSession(other, meeting, start)))
				.map(Meeting::getScheduledAt)
				.min(Comparator.naturalOrder());
	}

	private static void refuse(Instant taken) {
		throw new ConflictException(Texts.forRequest("error.mentorAlreadyBooked", taken));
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
