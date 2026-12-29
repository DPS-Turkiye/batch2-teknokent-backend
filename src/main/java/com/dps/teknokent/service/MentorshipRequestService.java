package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipWorkspaceTab;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.AcceptProposedSlotRequest;
import com.dps.teknokent.dto.requests.CreateMentorshipRequestSubmission;
import com.dps.teknokent.dto.requests.DecideMentorshipRequest;
import com.dps.teknokent.dto.requests.PostMentorMessageRequest;
import com.dps.teknokent.dto.requests.RecommendationEvidenceSubmission;
import com.dps.teknokent.dto.requests.RecommendationSnapshotSubmission;
import com.dps.teknokent.dto.requests.ReplyToMentorshipRequest;
import com.dps.teknokent.dto.requests.ScheduleMentorshipRequest;
import com.dps.teknokent.dto.requests.UpdatePlannedSessionsRequest;
import com.dps.teknokent.dto.requests.WithdrawMentorshipRequest;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.MentorEvidenceResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorshipRequestMessageResponse;
import com.dps.teknokent.dto.responses.MentorshipRequestResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.RecommendationSnapshotResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.MentorshipRequestMessage;
import com.dps.teknokent.entity.MentorshipRequestRecommendationItem;
import com.dps.teknokent.entity.MentorshipRequestRecommendationRun;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.RecommendationEvidenceSnapshot;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorshipRequestMessageRepository;
import com.dps.teknokent.repository.MentorshipRequestRecommendationRunRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.MentorshipRequestWorkspaceQuery;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.StoredDocumentRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProposedSlots;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MentorshipRequestService {

	/** A request meeting's length when neither a slot nor the mentor's profile gives one. */
	static final int FALLBACK_MEETING_MINUTES = 45;
	/** The chat a request belongs to, on each side's messages page. */
	static final String MENTOR_CHAT_PATH = "/mentor-dashboard/messages?request=";
	static final String MENTEE_CHAT_PATH = "/messages?request=";

	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRequestWorkspaceQuery mentorshipRequestWorkspaceQuery;
	private final MentorshipRequestRecommendationRunRepository recommendationRunRepository;
	private final MentorshipRequestMessageRepository mentorshipRequestMessageRepository;
	private final StoredDocumentRepository storedDocumentRepository;
	private final MentorAvailabilitySlotRepository mentorAvailabilitySlotRepository;
	private final MeetingRepository meetingRepository;
	private final DomainLookupService domainLookupService;
	private final MentorProfileService mentorProfileService;
	private final MenteeProgramService menteeProgramService;
	private final ProgramRepository programRepository;
	private final NotificationService notificationService;
	private final MailService mailService;
	private final DocumentRequestService documentRequestService;
	private final ActivityMailService activityMailService;
	private final NotificationPreferenceService notificationPreferenceService;
	private final StartupAccessService startupAccessService;
	private final MentorEmailAccess mentorEmailAccess;
	private final MentorIntakeService mentorIntakeService;
	private final MentorMeetingCapService mentorMeetingCapService;
	private final MentorCalendarGuard mentorCalendar;
	private final NotificationMailer notificationMailer;

	/**
	 * The caller names one of their own scopes; none named is their own team's, never "everyone".
	 */
	@Transactional(readOnly = true)
	public List<MentorshipRequestResponse> findAll(UUID actorId, @Nullable UUID requesterId,
			@Nullable UUID mentorId, @Nullable UUID requestedOrganizationId) {
		UUID organizationId = requestedOrganizationId;
		AppUser actor = domainLookupService.requireUser(actorId);
		if (requesterId == null && mentorId == null && organizationId == null) {
			// No scope named: the caller's own team's, and none for a caller without a team.
			if (actor.getOrganization() == null) {
				return List.of();
			}
			organizationId = actor.getOrganization().getId();
		}
		requireMayList(actor, requesterId, mentorId, organizationId);
		List<MentorshipRequest> requests;
		if (mentorId != null) {
			requests = mentorshipRequestRepository.findByMentorIdOrderByCreatedAtDesc(mentorId);
		} else if (organizationId != null) {
			requests = mentorshipRequestRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId);
		} else {
			requests = mentorshipRequestRepository.findByRequesterIdOrderByCreatedAtDesc(
					Objects.requireNonNull(requesterId));
		}
		return toResponses(requests, actor);
	}

	/**
	 * A list scope names the caller's own requests: theirs as the mentor or as the requester, or a startup's for its
	 * team and staff (admins, its program's coordinators). The first scope named is the one listed.
	 */
	private void requireMayList(AppUser actor, @Nullable UUID requesterId, @Nullable UUID mentorId,
			@Nullable UUID organizationId) {
		boolean allowed;
		if (mentorId != null) {
			allowed = mentorId.equals(actor.getId()) || actor.has(UserRole.ADMIN);
		} else if (organizationId != null) {
			allowed = startupAccessService.isTeamOrStaff(actor, organizationId);
		} else {
			allowed = requesterId == null || requesterId.equals(actor.getId()) || actor.has(UserRole.ADMIN);
		}
		if (!allowed) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
		}
	}

	/** One tab of the caller's requests, under the scope rules of {@link #findAll}. */
	@Transactional(readOnly = true)
	public PageResponse<MentorshipRequestResponse> findWorkspacePage(
			UUID actorId,
			UUID mentorId,
			UUID requestedOrganizationId,
			MentorshipWorkspaceTab tab,
			Pageable pageable) {
		UUID organizationId = requestedOrganizationId;
		AppUser actor = domainLookupService.requireUser(actorId);
		if (mentorId == null && organizationId == null) {
			if (actor.getOrganization() == null) {
				return PageResponse.of(List.of(), Math.max(pageable.getPageNumber(), 0), pageable.getPageSize(), 0);
			}
			organizationId = actor.getOrganization().getId();
		}
		requireMayList(actor, null, mentorId, organizationId);
		Pageable safePageable = PageRequest.of(
				Math.max(pageable.getPageNumber(), 0),
				Math.max(pageable.getPageSize(), 1),
				pageable.getSort().isSorted() ? pageable.getSort() : Sort.by(Sort.Direction.DESC, "createdAt"));
		Page<MentorshipRequest> page = mentorshipRequestWorkspaceQuery.findPage(
				mentorId,
				organizationId,
				tab,
				safePageable,
				Instant.now());
		return PageResponse.of(
				toResponses(page.getContent(), actor), page.getNumber(), page.getSize(), page.getTotalElements());
	}

	/**
	 * One request, for its mentor, its startup's team and staff; anyone else is told it does not exist. The
	 * requester's teammates get it without the chat (see {@link #isChatReadableBy}).
	 */
	@Transactional(readOnly = true)
	public MentorshipRequestResponse findById(UUID id, UUID actorId) {
		MentorshipRequest request = requireReadable(id, actorId);
		return toResponse(request, isChatReadableBy(request, domainLookupService.requireUser(actorId)));
	}

	/**
	 * A request the requester sends for their own startup; without a startup named it is the requester's.
	 *
	 * @param requesterId the caller
	 */
	@Transactional
	public MentorshipRequestResponse submit(UUID requesterId, CreateMentorshipRequestSubmission request) {
		AppUser requester = domainLookupService.requireUser(requesterId);
		UUID own = requester.getOrganization() == null ? null : requester.getOrganization().getId();
		if (own == null || (request.organizationId() != null && !own.equals(request.organizationId()))) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.mentorshipRequestOwnStartup"));
		}
		return create(request.from(requesterId, own));
	}

	@Transactional
	public MentorshipRequestResponse create(CreateMentorshipRequestSubmission request) {
		if (request.requesterId().equals(request.mentorId())) {
			throw new InvalidRequestException(Texts.forRequest("error.selfMentorshipRequest"));
		}
		AppUser requester = domainLookupService.requireUser(request.requesterId());
		if (!requester.has(UserRole.MENTEE)) {
			throw new InvalidRequestException("Requester must have the MENTEE role");
		}

		AppUser mentor = domainLookupService.requireUser(request.mentorId());
		if (!mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Selected user does not have the MENTOR role");
		}
		if (!MeetingSlotTimes.allBookable(ProposedSlots.preferred(request.requesterMessage()))) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}

		Organization organization = domainLookupService.requireOrganization(request.organizationId());
		if (organization.getApprovalStatus() != UserAccountStatus.APPROVED) {
			throw new InvalidRequestException(Texts.forRequest("error.startupNotApproved"));
		}
		Optional<UUID> programId = menteeProgramService.programOf(organization);
		if (programId.isPresent()
				&& !menteeProgramService.acceptedMentorIds(programId.get()).contains(mentor.getId())) {
			throw new InvalidRequestException(Texts.forRequest("error.mentorOutsideProgram"));
		}
		mentorIntakeService.requireOpen(mentor.getId(), organization, programId);
		mentorMeetingCapService.requireRoom(mentor.getId(), ProposedSlots.preferred(request.requesterMessage())
				.stream()
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.toList());
		MentorshipRequest mentorshipRequest = MentorshipRequest.fromRequest(request, requester, organization, mentor);
		programId.flatMap(programRepository::findById).ifPresent(mentorshipRequest::setProgram);
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(mentorshipRequest);
		if (request.recommendationSnapshot() != null) {
			saveRecommendationSnapshot(savedRequest, request.recommendationSnapshot());
		}
		String title = Texts.get(mentor, "notification.newRequest.title");
		String body = Texts.get(mentor, "notification.newRequest.body", requester.getFullName(),
				savedRequest.getSupportArea());
		notificationService.create(mentor, title, body, "/mentor-dashboard");
		mailService.sendAfterCommit(
				mentor.getEmail(),
				title,
				Texts.get(mentor, "mail.newRequest.body", mentor.getFullName(), body,
						mailService.link("/mentor-dashboard"), newRequestDetails(mentor, savedRequest)),
				null,
				() -> notificationPreferenceService.allowsEmail(mentor.getId(), NotificationCategory.GENERAL),
				NotificationMailer.NOTIFICATION_SETTINGS_PATH);
		return toResponse(savedRequest);
	}

	@Transactional
	public MentorshipRequestResponse decide(UUID id, DecideMentorshipRequest decision) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		AppUser mentor = domainLookupService.requireUser(decision.mentorId());
		if (!request.getMentor().getId().equals(mentor.getId()) || !mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Only the assigned mentor can decide this request");
		}
		// An accepted request that never got a meeting would wait in the mentor's Talepler forever; the mentor may
		// decline it, with a reason the team reads.
		boolean declinesStuckAccept = request.getStatus() == MentorshipRequestStatus.ACCEPTED
				&& decision.status() == MentorshipRequestStatus.DECLINED;
		if (declinesStuckAccept) {
			requireStuckAccept(request, decision.message());
		} else if (request.getStatus() != MentorshipRequestStatus.PENDING
				&& request.getStatus() != MentorshipRequestStatus.MORE_INFO_REQUESTED) {
			throw new InvalidRequestException("Only pending requests can be decided");
		}
		if (decision.status() != MentorshipRequestStatus.ACCEPTED
				&& decision.status() != MentorshipRequestStatus.DECLINED
				&& decision.status() != MentorshipRequestStatus.MORE_INFO_REQUESTED
				&& decision.status() != MentorshipRequestStatus.COUNTER_PROPOSED) {
			throw new InvalidRequestException(
					"Decision status must be ACCEPTED, DECLINED, MORE_INFO_REQUESTED, or COUNTER_PROPOSED");
		}
		if (decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED
				&& ProposedSlots.parse(decision.message()).isEmpty()) {
			throw new InvalidRequestException("At least one proposed slot is required");
		}
		if (decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED
				&& !MeetingSlotTimes.allBookable(ProposedSlots.parse(decision.message()))) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}

		String message = TextUtils.trim(decision.message());
		request.recordDecision(decision.status(), message);
		if (decision.status() == MentorshipRequestStatus.MORE_INFO_REQUESTED) {
			saveMessage(request, mentor, MentorshipRequestMessageType.MENTOR_QUESTION, message, null);
		} else if (decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED) {
			saveMessage(request, mentor, MentorshipRequestMessageType.MENTOR_MESSAGE, message, null);
		}
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(request);
		if (decision.status() == MentorshipRequestStatus.MORE_INFO_REQUESTED
				|| decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED) {
			// The decision mail below already carries the question or the proposed times.
			mentorshipRequestRepository.markMenteeMailed(savedRequest.getId(), Instant.now());
		}
		if (decision.status() != MentorshipRequestStatus.DECLINED) {
			documentRequestService.saveTitlesOnRequest(savedRequest, mentor, decision.requestedDocuments());
		}
		Instant meetingAt = null;
		if (decision.status() == MentorshipRequestStatus.ACCEPTED) {
			Instant chosen = MeetingSlotTimes.parseFromDecisionMessage(message);
			meetingAt = chosen != null ? chosen : firstOpenPreferredSlot(savedRequest);
			ensureMeetingForAccepted(savedRequest, meetingAt);
		}
		notificationService.createAndMail(
				request.getRequester(),
				NotificationCategory.GENERAL,
				decision.status() == MentorshipRequestStatus.ACCEPTED
						? Texts.get(request.getRequester(), "notification.requestAccepted.title")
						: decision.status() == MentorshipRequestStatus.DECLINED
								? Texts.get(request.getRequester(), "notification.requestDeclined.title")
								: decision.status() == MentorshipRequestStatus.COUNTER_PROPOSED
										? Texts.get(request.getRequester(), "notification.requestCounterProposed.title")
										: Texts.get(request.getRequester(), "notification.requestInfoNeeded.title"),
				decisionText(request.getRequester(), mentor, decision.status(), message, meetingAt),
				"/mentor-request/status?request=" + request.getId());
		return toResponse(savedRequest);
	}

	/**
	 * The same "has a meeting" rule as the Talepler tab: a meeting linked to the request, or for a request without
	 * one, any unlinked meeting between this mentor and team.
	 */
	private void requireStuckAccept(MentorshipRequest request, @Nullable String reason) {
		if (TextUtils.normalizeOptional(reason) == null) {
			throw new InvalidRequestException(Texts.forRequest("error.declineReasonRequired"));
		}
		// A cancelled meeting is not one: after it the request is as stuck as one that never had a meeting.
		boolean hasMeeting = meetingRepository.existsByMentorshipRequestIdAndStatusNot(request.getId(),
				MeetingStatus.CANCELLED)
				|| meetingRepository.existsByMentorshipRequestIsNullAndMentorIdAndOrganizationIdAndStatusNot(
						request.getMentor().getId(), request.getOrganization().getId(), MeetingStatus.CANCELLED);
		if (hasMeeting) {
			throw new ConflictException(Texts.forRequest("error.acceptedRequestHasMeeting"));
		}
	}

	/**
	 * The team, program and preferred times under the new-request mail's sentence, each on its own line, ending in a
	 * blank line; one the request does not have is left out, and with none of them it is empty. The times are the
	 * ones the mentee picked, in words, never the {@code preferredSlots:} line they are stored in.
	 */
	private static String newRequestDetails(AppUser reader, MentorshipRequest request) {
		List<String> lines = new ArrayList<>();
		String team = Organization.visibleName(request.getOrganization());
		if (team != null && !team.isBlank()) {
			lines.add(Texts.get(reader, "mail.newRequest.team", team.trim()));
		}
		String program = request.getProgram() == null ? null : request.getProgram().getName();
		if (program != null && !program.isBlank()) {
			lines.add(Texts.get(reader, "mail.newRequest.program", program.trim()));
		}
		List<Instant> times = ProposedSlots.preferred(request.getRequesterMessage()).stream()
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.sorted()
				.toList();
		if (times.size() == 1) {
			lines.add(Texts.get(reader, "mail.newRequest.time", times.getFirst()));
		} else if (times.size() > 1) {
			lines.add(Texts.get(reader, "mail.newRequest.times"));
			times.forEach(at -> lines.add("- " + MeetingSlotTimes.formatForPeople(at, reader.getPreferredLanguage())));
		}
		return lines.isEmpty() ? "" : String.join("\n", lines) + "\n\n";
	}

	/**
	 * What the mentee reads in the notification, its push and its mail. An acceptance or a counter-proposal carries
	 * machine-readable times in its stored message, so it is said in words; a decline reason or a question is the
	 * mentor's own text and goes as written.
	 */
	private static String decisionText(AppUser reader, AppUser mentor, MentorshipRequestStatus status,
			String message, @Nullable Instant meetingAt) {
		return switch (status) {
		case ACCEPTED -> meetingAt == null
				? Texts.get(reader, "notification.requestAcceptedNoTime.body", mentor.getFullName())
				: Texts.get(reader, "notification.requestAccepted.body", mentor.getFullName(),
						MeetingSlotTimes.formatForPeople(meetingAt, reader.getPreferredLanguage()));
		case COUNTER_PROPOSED -> Texts.get(reader, "notification.requestCounterProposed.body", mentor.getFullName());
		default -> message == null ? "" : message;
		};
	}

	@Transactional
	public MentorshipRequestResponse acceptProposedSlot(UUID id, AcceptProposedSlotRequest acceptance) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		if (!request.getRequester().getId().equals(acceptance.requesterId())) {
			throw new InvalidRequestException("Only the requester can accept a proposed slot");
		}
		if (request.getStatus() != MentorshipRequestStatus.COUNTER_PROPOSED) {
			throw new InvalidRequestException("Only counter-proposed requests can accept a slot");
		}
		String selectedSlot = TextUtils.trim(acceptance.selectedSlot());
		if (!ProposedSlots.contains(request.getMentorMessage(), selectedSlot)) {
			throw new InvalidRequestException("Selected slot is not among the mentor proposals");
		}
		request.recordDecision(MentorshipRequestStatus.ACCEPTED, "Görüşme saati: " + selectedSlot);
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(request);
		ensureMeetingForAccepted(savedRequest, MeetingSlotTimes.parseMachineSlot(selectedSlot));
		notificationService.create(
				request.getMentor(),
				NotificationCategory.MEETING_CHANGE,
				Texts.get(request.getMentor(), "notification.slotChosen.title"),
				Texts.get(request.getMentor(), "notification.slotChosen.body", request.getRequester().getFullName()),
				"/mentorships");
		Instant startsAt = MeetingSlotTimes.parseMachineSlot(selectedSlot);
		if (startsAt != null) {
			activityMailService.send(request.getMentor(), NotificationCategory.MEETING_CHANGE, "mail.slotChosen",
					"/mentorships", request.getRequester().getFullName(), startsAt);
		}
		return toResponse(savedRequest);
	}

	@Transactional
	public MentorshipRequestResponse reply(UUID id, ReplyToMentorshipRequest reply) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		if (!request.getRequester().getId().equals(reply.requesterId())) {
			throw new InvalidRequestException("Only the requester can reply to this request");
		}
		if (!request.takesMessages()) {
			throw new InvalidRequestException("A message can only be sent on an open mentorship request");
		}
		boolean isReplyingToInfoRequest = request.getStatus() == MentorshipRequestStatus.MORE_INFO_REQUESTED
				&& !Boolean.FALSE.equals(reply.answersQuestion());
		saveMessage(request, request.getRequester(),
				isReplyingToInfoRequest ? MentorshipRequestMessageType.MENTEE_REPLY
						: MentorshipRequestMessageType.MENTEE_MESSAGE,
				TextUtils.trim(reply.message()), reply.documentId());
		if (isReplyingToInfoRequest) {
			request.markReplied();
		}
		notificationService.create(
				request.getMentor(),
				NotificationCategory.MESSAGE,
				Texts.get(request.getMentor(),
						isReplyingToInfoRequest ? "notification.infoReplied.title"
								: "notification.startupMessage.title"),
				Texts.get(request.getMentor(), "notification.sentMessage.body", request.getRequester().getFullName()),
				isReplyingToInfoRequest ? "/mentor-dashboard" : MENTOR_CHAT_PATH + request.getId());
		return toResponse(mentorshipRequestRepository.saveAndFlush(request));
	}

	@Transactional
	public MentorshipRequestResponse postMentorMessage(UUID id, PostMentorMessageRequest postMessage) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		if (!request.getMentor().getId().equals(postMessage.mentorId())) {
			throw new InvalidRequestException("Only the assigned mentor can message this request");
		}
		if (!request.takesMessages()) {
			throw new InvalidRequestException("Messages can only be sent on an open mentorship request");
		}
		saveMessage(request, request.getMentor(), MentorshipRequestMessageType.MENTOR_MESSAGE,
				TextUtils.trim(postMessage.message()), postMessage.documentId());
		notificationService.create(
				request.getRequester(),
				NotificationCategory.MESSAGE,
				Texts.get(request.getRequester(), "notification.mentorMessage.title"),
				Texts.get(request.getRequester(), "notification.sentMessage.body", request.getMentor().getFullName()),
				MENTEE_CHAT_PATH + request.getId());
		return toResponse(request);
	}

	@Transactional
	public MentorshipRequestResponse updatePlannedSessions(UUID id, UpdatePlannedSessionsRequest update) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		if (!request.getMentor().getId().equals(update.mentorId())) {
			throw new InvalidRequestException("Only the assigned mentor can plan the sessions of this request");
		}
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException("Sessions can only be planned after the request is accepted");
		}
		request.planSessions(update.plannedSessionCount());
		return toResponse(mentorshipRequestRepository.saveAndFlush(request));
	}

	@Transactional
	public MentorshipRequestResponse markRead(UUID id, UUID actorId) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		AppUser reader = domainLookupService.requireUser(actorId);
		if (!request.isBetween(reader)) {
			throw new InvalidRequestException("You are not part of this conversation");
		}
		markRead(request, reader);
		return toResponse(request);
	}

	@Transactional
	public MentorshipRequestResponse withdraw(UUID id, WithdrawMentorshipRequest withdrawal) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		if (!request.getRequester().getId().equals(withdrawal.requesterId())) {
			throw new InvalidRequestException("Only the requester can withdraw this request");
		}
		if (request.getStatus() != MentorshipRequestStatus.PENDING
				&& request.getStatus() != MentorshipRequestStatus.MORE_INFO_REQUESTED
				&& request.getStatus() != MentorshipRequestStatus.COUNTER_PROPOSED) {
			throw new InvalidRequestException("Only an unanswered request can be withdrawn");
		}
		request.withdraw();
		MentorshipRequest savedRequest = mentorshipRequestRepository.saveAndFlush(request);
		notifyMentorOfWithdrawal(savedRequest);
		return toResponse(savedRequest);
	}

	/**
	 * The mentor was told when the request came in, so they are told when it is taken back: in the app, and by
	 * e-mail like the new-request one, which follows only their own e-mail switch.
	 */
	private void notifyMentorOfWithdrawal(MentorshipRequest request) {
		AppUser mentor = request.getMentor();
		String title = Texts.get(mentor, "notification.requestWithdrawn.title");
		String body = Texts.get(mentor, "notification.requestWithdrawn.body", request.getRequester().getFullName(),
				request.getSupportArea());
		String path = "/mentor-dashboard";
		notificationService.create(mentor, NotificationCategory.GENERAL, title, body, path);
		notificationMailer.send(mentor, NotificationCategory.GENERAL, "mail.notification", path, title, body);
	}

	/**
	 * Under the same rule as {@link #findById(UUID, UUID)}.
	 */
	@Transactional(readOnly = true)
	public List<MentorAvailabilitySlotResponse> findAvailability(UUID id, UUID actorId) {
		MentorshipRequest request = requireReadable(id, actorId);
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException("Availability is available after the request is accepted");
		}
		List<MentorAvailabilitySlot> slots = mentorAvailabilitySlotRepository
				.findByMentorIdAndStartsAtAfterOrderByStartsAtAsc(
						request.getMentor().getId(), MeetingSlotTimes.earliestBookable());
		if (slots.isEmpty()) {
			return List.of();
		}
		MentorAvailabilitySlot last = slots.getLast();
		// One read of the mentor's calendar for every slot; a slot another meeting overlaps is not offered.
		MentorCalendarGuard.Calendar calendar = mentorCalendar.calendarOf(request.getMentor().getId(),
				slots.getFirst().getStartsAt(), last.getStartsAt().plus(Duration.ofMinutes(last.getDurationMinutes())));
		// Nor is one in a week or month the mentor's meeting cap has filled.
		return mentorMeetingCapService.withRoom(request.getMentor().getId(), slots.stream()
				.filter(slot -> calendar.isFree(slot.getStartsAt(), slot.getDurationMinutes()))
				.map(slot -> new MentorAvailabilitySlotResponse(slot.getId(), slot.getStartsAt(),
						slot.getDurationMinutes(), false))
				.toList(), MentorAvailabilitySlotResponse::startsAt);
	}

	@Transactional
	public MeetingResponse scheduleMeeting(UUID id, ScheduleMentorshipRequest booking) {
		mentorshipRequestRepository.lockById(id);
		MentorshipRequest request = requireRequest(id);
		if (!request.getRequester().getId().equals(booking.requesterId())) {
			throw new InvalidRequestException("Only the requester can schedule this meeting");
		}
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException("A meeting can only be scheduled after the request is accepted");
		}
		if (meetingRepository.findLiveByMentorshipRequestId(request.getId()).isPresent()) {
			throw new InvalidRequestException("A meeting has already been scheduled for this request");
		}

		MentorAvailabilitySlot slot = mentorAvailabilitySlotRepository.findById(booking.slotId())
				.orElseThrow(() -> new ResourceNotFoundException("Availability slot not found: " + booking.slotId()));
		if (!slot.getMentor().getId().equals(request.getMentor().getId())) {
			throw new InvalidRequestException("The selected slot is not available for this request");
		}
		if (slot.getStartsAt().isBefore(MeetingSlotTimes.earliestBookable())) {
			throw new InvalidRequestException(Texts.forRequest("error.slotTooSoon"));
		}
		Meeting meeting = Meeting.forMentorshipRequest(request, slot);
		mentorCalendar.requireFree(meeting);
		// After requireFree, which locks the mentor: a second booking of the period's last place waits and is refused.
		mentorMeetingCapService.requireRoom(request.getMentor().getId(), List.of(slot.getStartsAt()));
		Meeting savedMeeting = meetingRepository.saveAndFlush(meeting);
		notificationService.createAndMail(
				request.getMentor(),
				NotificationCategory.MEETING_CHANGE,
				Texts.get(request.getMentor(), "notification.meetingPlanned.title"),
				Texts.get(request.getMentor(), "notification.slotBooked.body", request.getRequester().getFullName()),
				"/mentor-dashboard/calendar");
		return MeetingResponse.fromEntity(savedMeeting);
	}

	/**
	 * Under the same rule as {@link #findById(UUID, UUID)}, with e-mails only where {@link MentorEmailAccess}
	 * allows.
	 */
	@Transactional(readOnly = true)
	public List<MentorProfileResponse> findAlternatives(UUID id, UUID actorId) {
		MentorshipRequest request = requireReadable(id, actorId);
		UUID current = request.getMentor().getId();
		List<MentorProfileResponse> alternatives = request.getProgram() == null
				? mentorProfileService.findAllExcept(current)
				: mentorProfileService.findAmongExcept(
						menteeProgramService.acceptedMentorIds(request.getProgram().getId()), current);
		return mentorIntakeService.markedFor(actorId, mentorEmailAccess.asSeenBy(actorId, alternatives));
	}

	private void saveRecommendationSnapshot(
			MentorshipRequest request,
			RecommendationSnapshotSubmission snapshot) {
		long selectedCount = snapshot.recommendations().stream().filter(item -> item.selected()).count();
		boolean selectedMentorMatches = snapshot.recommendations().stream()
				.anyMatch(item -> item.selected() && item.mentorId().equals(request.getMentor().getId()));
		Set<Integer> ranks = snapshot.recommendations().stream().map(item -> item.rank()).collect(Collectors.toSet());
		Set<UUID> mentorIds = snapshot.recommendations().stream().map(item -> item.mentorId())
				.collect(Collectors.toSet());
		if (selectedCount != 1 || !selectedMentorMatches) {
			throw new InvalidRequestException("Recommendation snapshot must select the request mentor exactly once");
		}
		if (ranks.size() != snapshot.recommendations().size()
				|| mentorIds.size() != snapshot.recommendations().size()) {
			throw new InvalidRequestException("Recommendation snapshot ranks and mentors must be unique");
		}

		Map<UUID, MentorProfileResponse> canonicalMentors = mentorProfileService.findAll().stream()
				.collect(Collectors.toMap(MentorProfileResponse::id, Function.identity()));
		if (!canonicalMentors.keySet().containsAll(mentorIds)) {
			throw new InvalidRequestException("Recommendation snapshot contains an unknown mentor");
		}

		MentorshipRequestRecommendationRun run = MentorshipRequestRecommendationRun.fromSubmission(request, snapshot);

		List<MentorshipRequestRecommendationItem> items = snapshot.recommendations().stream()
				.map(submission -> {
					MentorProfileResponse canonicalMentor = Objects.requireNonNull(
							canonicalMentors.get(submission.mentorId()),
							"every snapshot mentor was checked to be a known mentor above");
					return MentorshipRequestRecommendationItem.fromSubmission(
							run, submission, domainLookupService.requireUser(submission.mentorId()), canonicalMentor,
							submission.evidence().stream()
									.map(evidence -> toValidatedEvidenceSnapshot(canonicalMentor, evidence))
									.toList());
				})
				.toList();
		run.replaceRecommendations(items);
		recommendationRunRepository.saveAndFlush(run);
	}

	private RecommendationEvidenceSnapshot toValidatedEvidenceSnapshot(
			MentorProfileResponse mentor, RecommendationEvidenceSubmission submission) {
		MentorEvidenceResponse canonical = mentor.recommendationEvidence().stream()
				.filter(evidence -> evidence.category().equals(TextUtils.trim(submission.category()))
						&& evidence.claim().equals(TextUtils.trim(submission.claim()))
						&& evidence.quote().equals(TextUtils.trim(submission.quote()))
						&& java.util.Objects.equals(evidence.sourcePage(), submission.sourcePage())
						&& evidence.profileVersion().equals(TextUtils.trim(submission.profileVersion())))
				.findFirst()
				.orElseThrow(() -> new InvalidRequestException(
						"Recommendation evidence must come from the mentor's confirmed profile"));
		return RecommendationEvidenceSnapshot.fromEvidence(canonical);
	}

	private MentorshipRequest requireReadable(UUID id, UUID actorId) {
		MentorshipRequest request = requireRequest(id);
		if (!isReadableBy(request, domainLookupService.requireUser(actorId))) {
			throw new ResourceNotFoundException("Mentorship request not found: " + id);
		}
		return request;
	}

	/** Its mentor, a member of its startup's team, an admin, or a coordinator of the startup's program. */
	boolean isReadableBy(MentorshipRequest request, AppUser actor) {
		return takesPartIn(request, actor)
				|| startupAccessService.isTeamOrStaff(actor, request.getOrganization().getId());
	}

	/**
	 * Who reads the messages of a request and opens the files sent in them: the mentor, the requester and staff. The
	 * requester's teammates see the request, not the chat.
	 */
	boolean isChatReadableBy(MentorshipRequest request, AppUser actor) {
		return isReadableBy(request, actor) && (request.isBetween(actor)
				|| startupAccessService.isStaff(actor, request.getOrganization().getId()));
	}

	private MentorshipRequest requireRequest(UUID id) {
		return mentorshipRequestRepository.findById(id)
				.orElseThrow(() -> new ResourceNotFoundException("Mentorship request not found: " + id));
	}

	private void saveMessage(
			MentorshipRequest request,
			AppUser author,
			MentorshipRequestMessageType messageType,
			String body,
			@Nullable UUID documentId) {
		MentorshipRequestMessage message = MentorshipRequestMessage.create(request, author, messageType, body);
		if (documentId != null) {
			message.setDocument(requireOwnSharedFile(documentId, author));
		}
		mentorshipRequestMessageRepository.saveAndFlush(message);
		// Writing a message means the author has read everything before it.
		markRead(request, author);
	}

	private void markRead(MentorshipRequest request, AppUser reader) {
		Instant now = Instant.now();
		request.markReadBy(reader, now);
		if (reader.getId().equals(request.getMentor().getId())) {
			mentorshipRequestRepository.markReadByMentor(request.getId(), now);
		} else {
			mentorshipRequestRepository.markReadByRequester(request.getId(), now);
		}
	}

	/**
	 * Sending a file opens it to everyone in the chat, so it must be the author's own upload and of the kind the chat
	 * uploads. Anything else reads as missing, so an id reveals nothing.
	 */
	private StoredDocument requireOwnSharedFile(UUID documentId, AppUser author) {
		return storedDocumentRepository.findById(documentId)
				.filter(document -> author.getId().equals(document.getUserId())
						&& document.getKind() == DocumentKind.OTHER)
				.orElseThrow(() -> new ResourceNotFoundException("Document not found: " + documentId));
	}

	// The mentor, or anyone on the startup's team.
	private static boolean takesPartIn(MentorshipRequest request, AppUser user) {
		if (user.getId().equals(request.getMentor().getId())) {
			return true;
		}
		return user.getOrganization() != null
				&& user.getOrganization().getId().equals(request.getOrganization().getId());
	}

	/**
	 * An accept that names no time (the quick accept on the mentor home) books the first time the mentee picked
	 * that is still ahead and free on the mentor's calendar, so the mentee isn't asked to pick again.
	 */
	private @Nullable Instant firstOpenPreferredSlot(MentorshipRequest request) {
		Instant now = Instant.now();
		return ProposedSlots.preferred(request.getRequesterMessage()).stream()
				.map(MeetingSlotTimes::parseMachineSlot)
				.filter(Objects::nonNull)
				.filter(startsAt -> startsAt.isAfter(now))
				.filter(startsAt -> mentorCalendar.isFree(request.getMentor().getId(), startsAt,
						meetingMinutes(request, startsAt)))
				.findFirst()
				.orElse(null);
	}

	private void ensureMeetingForAccepted(MentorshipRequest request, @Nullable Instant scheduledAt) {
		Meeting meeting = meetingRepository.findLiveByMentorshipRequestId(request.getId()).orElse(null);
		if (meeting == null) {
			if (scheduledAt == null) {
				return;
			}
			meeting = Meeting.forLoggedEntry(
					request,
					scheduledAt,
					meetingMinutes(request, scheduledAt),
					request.getSupportArea() + " — Mentorluk Görüşmesi",
					null,
					null,
					MeetingStatus.SCHEDULED,
					null,
					false);
			mentorCalendar.requireFree(meeting);
			meeting = meetingRepository.saveAndFlush(meeting);
		}
		documentRequestService.copyFromRequestToMeeting(request, meeting);
	}

	/** The length of the mentor's own slot at that time, else the mentor's default, else the fixed length. */
	private int meetingMinutes(MentorshipRequest request, Instant scheduledAt) {
		UUID mentorId = request.getMentor().getId();
		return mentorAvailabilitySlotRepository.findFirstByMentorIdAndStartsAt(mentorId, scheduledAt)
				.map(MentorAvailabilitySlot::getDurationMinutes)
				.filter(minutes -> minutes > 0)
				.orElseGet(() -> {
					OptionalInt profileMinutes = mentorProfileService.defaultMeetingDurationMinutes(mentorId);
					return profileMinutes.isPresent() && profileMinutes.getAsInt() > 0
							? profileMinutes.getAsInt()
							: FALLBACK_MEETING_MINUTES;
				});
	}

	/** For the mentor or the requester, who both read the chat. */
	private MentorshipRequestResponse toResponse(MentorshipRequest request) {
		return toResponse(request, true);
	}

	private MentorshipRequestResponse toResponse(MentorshipRequest request, boolean withMessages) {
		List<MentorshipRequestMessageResponse> messages = !withMessages
				? List.of()
				: mentorshipRequestMessageRepository.findByRequestIdOrderByCreatedAtAsc(request.getId())
						.stream()
						.map(MentorshipRequestMessageResponse::fromEntity)
						.toList();
		RecommendationSnapshotResponse recommendationSnapshot = recommendationRunRepository
				.findByRequestId(request.getId())
				.map(RecommendationSnapshotResponse::fromEntity)
				.orElse(null);
		return MentorshipRequestResponse.fromEntity(
				request, mentorMessage(request, withMessages), messages, recommendationSnapshot);
	}

	/**
	 * The mentor's question is a message of the chat too, so who does not read the chat does not get it here either.
	 * The times the mentor proposed and what they accepted with are the state of the request.
	 */
	private static @Nullable String mentorMessage(MentorshipRequest request, boolean withMessages) {
		String message = request.getMentorMessage();
		boolean isQuestion = request.getAcceptedAt() == null && !request.isMadeForCalendarMeeting()
				&& ProposedSlots.parse(message).isEmpty();
		return withMessages || !isQuestion ? message : null;
	}

	// Lists are polled (phone Mesajlar every 15 s), so messages and snapshots load once for the whole list.
	private List<MentorshipRequestResponse> toResponses(List<MentorshipRequest> requests, AppUser actor) {
		if (requests.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = requests.stream().map(MentorshipRequest::getId).toList();
		// The list's scope was checked; what is left is whether the caller reads the chats, asked once per startup.
		Map<UUID, Boolean> staffOf = new HashMap<>();
		Set<UUID> readable = requests.stream()
				.filter(request -> request.isBetween(actor) || staffOf.computeIfAbsent(
						request.getOrganization().getId(), id -> startupAccessService.isStaff(actor, id)))
				.map(MentorshipRequest::getId)
				.collect(Collectors.toSet());
		Map<UUID, List<MentorshipRequestMessageResponse>> messages = mentorshipRequestMessageRepository
				.findByRequestIdInOrderByCreatedAtAsc(readable)
				.stream()
				.collect(Collectors.groupingBy(
						message -> message.getRequest().getId(),
						Collectors.mapping(MentorshipRequestMessageResponse::fromEntity, Collectors.toList())));
		Map<UUID, RecommendationSnapshotResponse> snapshots = recommendationRunRepository.findByRequestIdIn(ids)
				.stream()
				.collect(Collectors.toMap(run -> run.getRequest().getId(), RecommendationSnapshotResponse::fromEntity));
		return requests.stream()
				.map(request -> MentorshipRequestResponse.fromEntity(
						request,
						mentorMessage(request, readable.contains(request.getId())),
						messages.getOrDefault(request.getId(), List.of()),
						snapshots.get(request.getId())))
				.toList();
	}
}
