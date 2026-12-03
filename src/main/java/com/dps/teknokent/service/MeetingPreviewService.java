package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.requests.MeetingRecipient;
import com.dps.teknokent.dto.requests.PreviewMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingPreviewResponse;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;

/**
 * Tells a mentor, before they send a session, how many teams it reaches, which other mentors of those programs they
 * may copy it to, and who is already booked then.
 */
@Service
@RequiredArgsConstructor
public class MeetingPreviewService {

	// ponytail: a meeting longer than a day is not seen as still running; an end column if those ever exist.
	private static final Duration LONGEST_MEETING = Duration.ofDays(1);

	private final MentorMeetingTargets mentorMeetingTargets;
	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;

	@Transactional(readOnly = true)
	public MeetingPreviewResponse preview(UUID mentorId, PreviewMeetingRequest request) {
		Set<UUID> teams = new HashSet<>();
		Set<UUID> others = new HashSet<>();
		for (MeetingRecipient recipient : new LinkedHashSet<>(request.recipients())) {
			MentorMeetingTargets.Target target = mentorMeetingTargets.resolve(mentorId,
					recipient.mentorshipRequestId(), recipient.programId(), recipient.organizationId());
			teams.add(target.organizationId());
			others.addAll(target.otherMentorIds());
		}
		Set<UUID> everyone = new HashSet<>(others);
		everyone.add(mentorId);
		Set<UUID> busy = busy(everyone, mentorId, request.scheduledAt(),
				request.scheduledAt().plus(Duration.ofMinutes(request.durationMinutes())));
		List<MeetingPreviewResponse.Mentor> otherMentors = appUserRepository.findAllById(others).stream()
				.map(mentor -> new MeetingPreviewResponse.Mentor(mentor.getId(), mentor.getFullName(),
						busy.contains(mentor.getId())))
				.sorted(Comparator.comparing(MeetingPreviewResponse.Mentor::fullName))
				.toList();
		return new MeetingPreviewResponse(teams.size(), busy.contains(mentorId), otherMentors);
	}

	private Set<UUID> busy(Set<UUID> mentorIds, UUID creatorId, Instant start, Instant end) {
		return meetingRepository.findByMentorIdInAndStatusAndScheduledAtBetween(mentorIds, MeetingStatus.SCHEDULED,
				start.minus(LONGEST_MEETING), end).stream()
				.filter(meeting -> meeting.getScheduledAt().isBefore(end)
						&& TranscriptBotCapacityService.endOf(meeting).isAfter(start))
				// ponytail: the caller's own meeting at the very same start is taken as this session, to which teams
				// are
				// being added; a creator column on the meeting tells the two apart exactly.
				.filter(meeting -> !(meeting.getMentor().getId().equals(creatorId)
						&& start.equals(meeting.getScheduledAt())))
				.map(meeting -> meeting.getMentor().getId())
				.collect(Collectors.toSet());
	}
}
