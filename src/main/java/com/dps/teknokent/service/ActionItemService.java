package com.dps.teknokent.service;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateActionItemRequest;
import com.dps.teknokent.dto.requests.UpdateActionItemRequest;
import com.dps.teknokent.dto.responses.ActionItemResponse;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ActionItemService {

	private static final int MAX_REQUESTS_PER_LOOKUP = 100;

	private final ActionItemRepository actionItemRepository;
	private final DomainLookupService domainLookupService;
	private final NotificationService notificationService;
	private final StartupAccessService startupAccessService;

	@Transactional(readOnly = true)
	public UUID resolveOrganizationId(UUID organizationId, UUID mentorshipRequestId) {
		if ((organizationId == null) == (mentorshipRequestId == null)) {
			throw new InvalidRequestException(
					"Provide exactly one of organizationId or mentorshipRequestId");
		}
		return organizationId != null
				? organizationId
				: domainLookupService.requireMentorshipRequest(mentorshipRequestId).getOrganization().getId();
	}

	/**
	 * A startup's items, for its team and staff (admins, its program's coordinators).
	 *
	 * @param actorId who reads; null only on the proxy's service credentials when it names nobody
	 */
	@Transactional(readOnly = true)
	public List<ActionItemResponse> findByOrganization(@Nullable UUID organizationId, @Nullable UUID actorId) {
		UUID scope = organizationId == null && actorId != null ? ownOrganizationId(actorId) : organizationId;
		if (scope == null) {
			if (actorId != null) {
				return List.of();
			}
			throw new InvalidRequestException(
					"Provide organizationId, or mentorshipRequestIds with the caller's organizationId or mentorId");
		}
		if (actorId != null) {
			startupAccessService.requireTeamOrStaff(actorId, scope);
		}
		return actionItemRepository.findByOrganizationIdOrderByCreatedAtDesc(scope).stream()
				.map(ActionItemResponse::fromEntity)
				.toList();
	}

	/**
	 * The app calls this with its service login, so it names the caller: a startup member's organization or a
	 * mentor. Requests that aren't the caller's are left out rather than refused, so a screen listing several
	 * still loads.
	 */
	@Transactional(readOnly = true)
	public List<ActionItemResponse> findByRequests(List<UUID> mentorshipRequestIds,
			@Nullable UUID requestedOrganizationId,
			@Nullable UUID mentorId, @Nullable UUID actorId) {
		UUID organizationId = requestedOrganizationId;
		UUID mentor = mentorId;
		if (organizationId == null && mentor == null && actorId != null) {
			// No scope named: the caller's own requests on their default side.
			if (MentoringSide.mentorByDefault(domainLookupService.requireUser(actorId))) {
				mentor = actorId;
			} else {
				organizationId = ownOrganizationId(actorId);
				if (organizationId == null) {
					return List.of();
				}
			}
		}
		if ((organizationId == null) == (mentor == null)) {
			throw new InvalidRequestException("Provide exactly one of organizationId or mentorId");
		}
		if (actorId != null) {
			if (organizationId != null) {
				startupAccessService.requireTeamOrStaff(actorId, organizationId);
			} else if (!actorId.equals(mentor) && !domainLookupService.requireUser(actorId).has(UserRole.ADMIN)) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
			}
		}
		if (mentorshipRequestIds.size() > MAX_REQUESTS_PER_LOOKUP) {
			throw new InvalidRequestException("Too many requests in one lookup.");
		}
		if (mentorshipRequestIds.isEmpty()) {
			return List.of();
		}
		List<ActionItem> items = organizationId != null
				? actionItemRepository
						.findByMentorshipRequestIdInAndMentorshipRequestOrganizationIdOrderByCreatedAtDesc(
								mentorshipRequestIds, organizationId)
				: actionItemRepository.findByMentorshipRequestIdInAndMentorshipRequestMentorIdOrderByCreatedAtDesc(
						mentorshipRequestIds, mentor);
		return items.stream()
				.map(ActionItemResponse::fromEntity)
				.toList();
	}

	/** The caller's own startup, which a signed-in caller's list means when it names no scope; null without one. */
	private @Nullable UUID ownOrganizationId(UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		return actor.getOrganization() == null ? null : actor.getOrganization().getId();
	}

	/**
	 * An item the caller adds: for their own startup (or one they are staff of), or as the mentor of the request or
	 * meeting it belongs to.
	 */
	@Transactional
	public ActionItemResponse create(UUID actorId, CreateActionItemRequest request) {
		UUID organizationId = resolveOrganizationId(request.organizationId(), request.mentorshipRequestId());
		AppUser actor = domainLookupService.requireUser(actorId);
		boolean mentor = (request.mentorshipRequestId() != null
				&& domainLookupService.requireMentorshipRequest(request.mentorshipRequestId()).getMentor().getId()
						.equals(actorId))
				|| (request.meetingId() != null && isMentorOf(domainLookupService.requireMeeting(request.meetingId()),
						actorId));
		if (!mentor && !startupAccessService.isTeamOrStaff(actor, organizationId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.startupTeamOnly"));
		}
		return create(request);
	}

	private static boolean isMentorOf(Meeting meeting, UUID userId) {
		return meeting.getMentor() != null && meeting.getMentor().getId().equals(userId);
	}

	/** An item whose scope the caller has already settled and checked. */
	@Transactional
	public ActionItemResponse create(CreateActionItemRequest request) {
		Organization organization = domainLookupService.requireOrganization(
				resolveOrganizationId(request.organizationId(), request.mentorshipRequestId()));
		Meeting meeting = request.meetingId() == null ? null : domainLookupService.requireMeeting(request.meetingId());
		if (meeting != null && !meeting.getOrganization().getId().equals(organization.getId())) {
			throw new InvalidRequestException("Meeting and action item must belong to the same organization");
		}

		MentorshipRequest mentorshipRequest = request.mentorshipRequestId() == null
				? null
				: domainLookupService.requireMentorshipRequest(request.mentorshipRequestId());

		ActionItem actionItem = ActionItem.fromRequest(request, organization, mentorshipRequest, meeting,
				domainLookupService.requireUser(request.ownerId()));
		return ActionItemResponse.fromEntity(actionItemRepository.saveAndFlush(actionItem));
	}

	/**
	 * The startup's team (or an admin) works its items off.
	 *
	 * @param actorId who changes it; null only on the proxy's service credentials when it names nobody
	 */
	@Transactional
	public ActionItemResponse update(UUID id, UUID organizationId, UUID mentorshipRequestId,
			@Nullable UUID actorId, UpdateActionItemRequest request) {
		// A signed-in caller naming no scope means their own startup's item.
		UUID own = organizationId == null && mentorshipRequestId == null && actorId != null
				? ownOrganizationId(actorId)
				: null;
		UUID scope = own != null ? own : resolveOrganizationId(organizationId, mentorshipRequestId);
		if (actorId != null) {
			AppUser actor = domainLookupService.requireUser(actorId);
			boolean teamMember = actor.getOrganization() != null && actor.getOrganization().getId().equals(scope);
			if (!teamMember && !actor.has(UserRole.ADMIN)) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.actionItemTeamOnly"));
			}
		}
		ActionItem actionItem = actionItemRepository
				.findByIdAndOrganizationId(id, scope)
				.orElseThrow(() -> new ResourceNotFoundException("Action item not found: " + id));

		boolean wasCompleted = actionItem.getStatus() == ActionItemStatus.COMPLETED;
		actionItem.apply(request,
				request.ownerId() == null ? null : domainLookupService.requireUser(request.ownerId()));
		ActionItem saved = actionItemRepository.saveAndFlush(actionItem);
		if (!wasCompleted && saved.getStatus() == ActionItemStatus.COMPLETED) {
			notifyMentorOfCompletion(saved);
		}
		return ActionItemResponse.fromEntity(saved);
	}

	// The mentor who set the task hears when the startup finishes it.
	private void notifyMentorOfCompletion(ActionItem item) {
		AppUser mentor = item.getMentorshipRequest() != null
				? item.getMentorshipRequest().getMentor()
				: item.getMeeting() == null ? null : item.getMeeting().getMentor();
		if (mentor == null) {
			return;
		}
		notificationService.createAndMail(
				mentor,
				NotificationCategory.STARTUP_ACTIVITY,
				Texts.get(mentor, "notification.taskCompleted.title"),
				Texts.get(mentor, "notification.taskCompleted.body", item.getOrganization().getName(), item.getTitle()),
				"/mentor-dashboard");
	}
}
