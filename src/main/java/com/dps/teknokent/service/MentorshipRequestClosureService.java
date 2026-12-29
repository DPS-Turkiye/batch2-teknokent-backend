package com.dps.teknokent.service;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ProgramTeamDetailResponse.ClosableRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Closes requests that were made by mistake: by a coordinator or an admin, and by themselves when the calendar session
 * that made them is cancelled. A closed request is DECLINED with its reason, as when its mentor closes it
 * ({@link MentorshipRequestService#decide}); its messages, files and notes stay.
 */
@Service
@RequiredArgsConstructor
public class MentorshipRequestClosureService {

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingRepository meetingRepository;
	private final CoordinatorProgramService programService;
	private final StartupAccessService startupAccessService;
	private final NotificationService notificationService;

	/**
	 * Closes a request for an admin or a coordinator of its program, and cancels its meeting if that is still to come.
	 * Only the requester and the mentor are told, once for both.
	 */
	@Transactional
	public void closeByStaff(UUID requestId, UUID actorId, String reason) {
		AppUser actor = programService.requireCoordinatorOrAdmin(actorId);
		// The mentor's answer, or a meeting booked at the same moment, waits for this and then sees it closed.
		mentorshipRequestRepository.lockById(requestId);
		MentorshipRequest request = requireRequest(requestId);
		if (!manages(actor, request)) {
			throw notFound(requestId);
		}
		if (!request.getStatus().isOpen() && request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new ConflictException(Texts.forRequest("error.requestAlreadyClosed"));
		}
		Meeting meeting = meetingRepository.findLiveByMentorshipRequestId(requestId).orElse(null);
		Instant meetingAt = meeting == null ? null : meeting.getScheduledAt();
		if (meeting != null) {
			cancelMeeting(meeting.getId(), actor, reason);
			// The guarded update cleared the persistence context.
			request = requireRequest(requestId);
		} else if (request.getStatus() == MentorshipRequestStatus.ACCEPTED && hasUnlinkedMeeting(request)) {
			throw new ConflictException(Texts.forRequest("error.acceptedRequestHasMeeting"));
		}
		request.recordDecision(MentorshipRequestStatus.DECLINED, reason);
		mentorshipRequestRepository.save(request);
		tellClosed(request, actor, meetingAt, reason);
	}

	/** The requests of a team that staff may close from this program's team panel, newest first. */
	@Transactional(readOnly = true)
	public List<ClosableRequest> closableRequests(UUID programId, UUID organizationId) {
		List<MentorshipRequest> requests = mentorshipRequestRepository
				.findByOrganizationIdOrderByCreatedAtDesc(organizationId).stream()
				.filter(request -> request.getProgram() == null || request.getProgram().getId().equals(programId))
				.filter(request -> request.getStatus().isOpen()
						|| request.getStatus() == MentorshipRequestStatus.ACCEPTED)
				.toList();
		if (requests.isEmpty()) {
			return List.of();
		}
		Map<UUID, Meeting> liveByRequest = new HashMap<>();
		Set<UUID> mentorsWithUnlinked = new HashSet<>();
		for (Meeting meeting : meetingRepository.findByOrganizationIdOrderByScheduledAtDesc(organizationId)) {
			if (meeting.getStatus() == MeetingStatus.CANCELLED) {
				continue;
			}
			if (meeting.getMentorshipRequest() != null) {
				liveByRequest.put(meeting.getMentorshipRequest().getId(), meeting);
			} else if (meeting.getMentor() != null) {
				mentorsWithUnlinked.add(meeting.getMentor().getId());
			}
		}
		Instant now = Instant.now();
		return requests.stream()
				.filter(request -> {
					Meeting meeting = liveByRequest.get(request.getId());
					return meeting != null
							? isUpcoming(meeting, now)
							: request.getStatus().isOpen()
									|| !mentorsWithUnlinked.contains(request.getMentor().getId());
				})
				.map(request -> {
					Meeting meeting = liveByRequest.get(request.getId());
					return new ClosableRequest(request.getId(), request.getMentor().getFullName(),
							request.getSupportArea(), request.getStatus(), request.getCreatedAt(),
							meeting == null ? null : meeting.getScheduledAt());
				})
				.toList();
	}

	/**
	 * Closes the requests the calendar made for these meetings, which are cancelled or about to be deleted. One that
	 * people have used since (a message, a task, a file, planned sessions or another meeting) stays open.
	 *
	 * @return the requests that were closed, for the notice about the meeting
	 */
	@Transactional
	public List<MentorshipRequest> closeUnusedCalendarRequests(Collection<UUID> meetingIds) {
		if (meetingIds.isEmpty()) {
			return List.of();
		}
		List<MentorshipRequest> closing = mentorshipRequestRepository.findUnusedAcceptedByMeetings(meetingIds)
				.stream().filter(MentorshipRequest::isMadeForCalendarMeeting).toList();
		closing.forEach(request -> {
			request.recordDecision(MentorshipRequestStatus.DECLINED,
					Texts.get(request.getRequester(), "text.calendarMeetingCancelled.requestClosed"));
			// The meeting never took place, so the two have not worked together because of it.
			request.setAcceptedAt(null);
		});
		return mentorshipRequestRepository.saveAll(closing);
	}

	private void cancelMeeting(UUID meetingId, AppUser actor, String reason) {
		Instant now = Instant.now();
		int cancelled = meetingRepository.cancelIfUpcoming(meetingId, actor, MeetingCancelCategory.OTHER,
				TextUtils.oneLine(reason), now, now.plus(MeetingService.LATE_CANCEL_WINDOW));
		if (cancelled == 0) {
			throw new ConflictException(Texts.forRequest("error.requestMeetingStarted"));
		}
	}

	private boolean manages(AppUser actor, MentorshipRequest request) {
		if (actor.has(UserRole.ADMIN)) {
			return true;
		}
		if (request.getProgram() == null) {
			return startupAccessService.coordinates(actor, request.getOrganization().getId());
		}
		UUID programId = request.getProgram().getId();
		return programService.managedPrograms(actor).stream().anyMatch(program -> program.getId().equals(programId));
	}

	private boolean hasUnlinkedMeeting(MentorshipRequest request) {
		return meetingRepository.existsByMentorshipRequestIsNullAndMentorIdAndOrganizationIdAndStatusNot(
				request.getMentor().getId(), request.getOrganization().getId(), MeetingStatus.CANCELLED);
	}

	private static boolean isUpcoming(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED && meeting.getScheduledAt() != null
				&& meeting.getScheduledAt().isAfter(now);
	}

	private void tellClosed(MentorshipRequest request, AppUser actor, @Nullable Instant meetingAt, String reason) {
		AppUser requester = request.getRequester();
		AppUser mentor = request.getMentor();
		String topic = TextUtils.oneLine(request.getSupportArea());
		// A mentee on their own has a team only behind the scenes, so the mentor reads their name.
		String team = Organization.visibleName(request.getOrganization());
		tell(requester, actor, Texts.get(requester, "notification.requestClosedByStaff.title"),
				Texts.get(requester, "notification.requestClosedByStaff.body", actor.getFullName(),
						mentor.getFullName(), topic),
				meetingAt, reason, "/mentor-request/status?request=" + request.getId());
		tell(mentor, actor, Texts.get(mentor, "notification.requestClosedByStaff.mentorTitle"),
				Texts.get(mentor, "notification.requestClosedByStaff.mentorBody", actor.getFullName(),
						team == null ? requester.getFullName() : TextUtils.oneLine(team), topic),
				meetingAt, reason, "/mentorships");
	}

	private void tell(AppUser reader, AppUser actor, String title, String closed, @Nullable Instant meetingAt,
			String reason, String href) {
		if (reader.getId().equals(actor.getId()) || reader.getStatus() == UserAccountStatus.DELETED) {
			return;
		}
		String text = closed;
		if (meetingAt != null) {
			text += " " + Texts.get(reader, "notification.requestClosedByStaff.meeting", meetingAt);
		}
		text += " " + Texts.get(reader, "notification.requestClosedByStaff.reason", TextUtils.oneLine(reason));
		// The notification is clipped to its column; the mail carries the whole text.
		notificationService.createAndMail(reader, NotificationCategory.GENERAL, title, text, href, text);
	}

	private MentorshipRequest requireRequest(UUID id) {
		return mentorshipRequestRepository.findById(id).orElseThrow(() -> notFound(id));
	}

	private static ResourceNotFoundException notFound(UUID id) {
		return new ResourceNotFoundException("Mentorship request not found: " + id);
	}
}
