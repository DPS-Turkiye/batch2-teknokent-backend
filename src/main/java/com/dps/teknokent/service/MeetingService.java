package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CancelMeetingRequest;
import com.dps.teknokent.dto.requests.CreateMeetingBatchRequest;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.InviteMeetingGuestRequest;
import com.dps.teknokent.dto.requests.LogMeetingRequest;
import com.dps.teknokent.dto.requests.MeetingRecipient;
import com.dps.teknokent.dto.requests.SubmitMeetingFeedbackRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.MeetingRemovalResponse;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class MeetingService {

	private static final int MAX_RATED_LOOKUP = 50;
	private static final String MENTOR_CALENDAR_HREF = "/mentor-dashboard/calendar";
	private static final String MENTEE_MEETINGS_HREF = "/mentorships?tab=active";
	/** A cancel closer to the start than this is recorded as late. */
	static final Duration LATE_CANCEL_WINDOW = Duration.ofHours(24);
	/** {@code notification.body} is VARCHAR(500); the mail carries the whole text. */
	private static final int NOTIFICATION_BODY_MAX = 500;
	/** Line breaks, control and text-direction characters, which could lay a mail out or turn its text around. */

	private final MeetingRepository meetingRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final DomainLookupService domainLookupService;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final AppUserRepository appUserRepository;
	private final NotificationService notificationService;
	private final DocumentRequestService documentRequestService;
	private final TranscriptBotCapacityService transcriptBotCapacity;
	private final MentorCalendarGuard mentorCalendar;
	private final ApplicationEventPublisher eventPublisher;
	private final MentorMeetingTargets mentorMeetingTargets;
	private final StartupAccessService startupAccessService;
	private final MentorshipRequestClosureService requestClosureService;
	private final RecordingConsentService consentService;
	private final EntityManager entityManager;
	private final Clock clock;

	@Autowired
	public MeetingService(
			MeetingRepository meetingRepository,
			MentorshipRequestRepository mentorshipRequestRepository,
			DomainLookupService domainLookupService,
			MeetingFeedbackRepository meetingFeedbackRepository,
			AppUserRepository appUserRepository,
			NotificationService notificationService,
			DocumentRequestService documentRequestService,
			TranscriptBotCapacityService transcriptBotCapacity,
			MentorCalendarGuard mentorCalendar,
			ApplicationEventPublisher eventPublisher,
			MentorMeetingTargets mentorMeetingTargets,
			StartupAccessService startupAccessService,
			MentorshipRequestClosureService requestClosureService,
			RecordingConsentService consentService,
			EntityManager entityManager) {
		this(meetingRepository, mentorshipRequestRepository, domainLookupService, meetingFeedbackRepository,
				appUserRepository, notificationService, documentRequestService, transcriptBotCapacity, mentorCalendar,
				eventPublisher, mentorMeetingTargets, startupAccessService, requestClosureService, consentService,
				entityManager, Clock.systemUTC());
	}

	MeetingService(
			MeetingRepository meetingRepository,
			MentorshipRequestRepository mentorshipRequestRepository,
			DomainLookupService domainLookupService,
			MeetingFeedbackRepository meetingFeedbackRepository,
			AppUserRepository appUserRepository,
			NotificationService notificationService,
			DocumentRequestService documentRequestService,
			TranscriptBotCapacityService transcriptBotCapacity,
			MentorCalendarGuard mentorCalendar,
			ApplicationEventPublisher eventPublisher,
			MentorMeetingTargets mentorMeetingTargets,
			StartupAccessService startupAccessService,
			MentorshipRequestClosureService requestClosureService,
			RecordingConsentService consentService,
			EntityManager entityManager,
			Clock clock) {
		this.meetingRepository = meetingRepository;
		this.mentorshipRequestRepository = mentorshipRequestRepository;
		this.domainLookupService = domainLookupService;
		this.meetingFeedbackRepository = meetingFeedbackRepository;
		this.appUserRepository = appUserRepository;
		this.notificationService = notificationService;
		this.documentRequestService = documentRequestService;
		this.transcriptBotCapacity = transcriptBotCapacity;
		this.mentorCalendar = mentorCalendar;
		this.eventPublisher = eventPublisher;
		this.mentorMeetingTargets = mentorMeetingTargets;
		this.startupAccessService = startupAccessService;
		this.requestClosureService = requestClosureService;
		this.consentService = consentService;
		this.entityManager = entityManager;
		this.clock = clock;
	}

	/**
	 * A mentor's own meetings, or a startup's for its team and staff (admins, its program's coordinators).
	 */
	@Transactional(readOnly = true)
	public List<MeetingResponse> findAll(UUID actorId, @Nullable UUID organizationId, @Nullable UUID mentorId) {
		UUID scope = organizationId;
		UUID mentor = mentorId;
		AppUser actor = domainLookupService.requireUser(actorId);
		if (mentor == null && scope == null) {
			// No scope named: the caller's own meetings on their default side, and none for a teamless member.
			if (MentoringSide.mentorByDefault(actor)) {
				mentor = actorId;
			} else if (actor.getOrganization() == null) {
				return List.of();
			} else {
				scope = actor.getOrganization().getId();
			}
		}
		requireMayList(actor, scope, mentor);
		// Without a mentor, the scope was named or defaulted above: never "every meeting".
		List<Meeting> meetings = mentor != null
				? meetingRepository.findByMentorIdOrderByScheduledAtDesc(mentor)
				: meetingRepository.findByOrganizationIdOrderByScheduledAtDesc(Objects.requireNonNull(scope));
		return meetings.stream()
				.map(MeetingResponse::fromEntity)
				.toList();
	}

	private void requireMayList(AppUser actor, @Nullable UUID organizationId, @Nullable UUID mentorId) {
		if (mentorId != null) {
			if (!mentorId.equals(actor.getId()) && !actor.has(UserRole.ADMIN)) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
			}
		} else if (organizationId != null && !startupAccessService.isTeamOrStaff(actor, organizationId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.startupTeamOnly"));
		}
	}

	/**
	 * A mentor's meeting with a startup they may plan one with (see {@link MentorMeetingTargets}), or a meeting of
	 * the caller's own team without a mentor. A mentor who already has a meeting with that team at that start gets that
	 * one back instead of a second; no other mentor gets a copy (see {@link #createBatch}).
	 */
	@Transactional
	public MeetingResponse create(UUID actorId, CreateMeetingRequest request) {
		if (request.mentorId() == null) {
			AppUser actor = domainLookupService.requireUser(actorId);
			UUID own = actor.getOrganization() == null ? null : actor.getOrganization().getId();
			if (own == null || (request.organizationId() != null && !own.equals(request.organizationId()))) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.startupTeamOnly"));
			}
			return MeetingResponse.fromEntity(createMeeting(request.withParties(own, null), true, null));
		}
		requireNoLink(request.meetLink());
		if (!request.mentorId().equals(actorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.ownRecordsOnly"));
		}
		return MeetingResponse.fromEntity(planWithTeam(actorId, request, Set.of(), new HashSet<>()));
	}

	/**
	 * A mentor's session with several teams, in one transaction so a failure leaves none of it behind. Each team gets
	 * one meeting; a team the mentor already meets at that start is left as it is. A program's other mentors get a copy
	 * only when named in {@code copyToMentorIds}, and each of them hears about it once.
	 */
	@Transactional
	public List<MeetingResponse> createBatch(UUID actorId, CreateMeetingBatchRequest batch) {
		requireNoLink(batch.meetLink());
		Set<UUID> copyTo = batch.copyToMentorIds() == null ? Set.of() : batch.copyToMentorIds();
		Set<UUID> copiedTo = new LinkedHashSet<>();
		Set<UUID> mentors = new HashSet<>(copyTo);
		mentors.add(actorId);
		mentorCalendar.lockMentors(mentors);
		Map<UUID, Meeting> byTeam = new LinkedHashMap<>();
		for (MeetingRecipient recipient : batch.recipients()) {
			Meeting meeting = planWithTeam(actorId, batch.forRecipient(actorId, recipient), copyTo, copiedTo);
			byTeam.putIfAbsent(meeting.getOrganization().getId(), meeting);
		}
		if (!copiedTo.isEmpty()) {
			notifyCopiedMentors(domainLookupService.requireUser(actorId), copiedTo, byTeam.size(),
					batch.scheduledAt());
		}
		return byTeam.values().stream().map(MeetingResponse::fromEntity).toList();
	}

	// A copy whose mentor is busy then, or that finds no free recording bot, is left out rather than failing the
	// session.
	private Meeting planWithTeam(UUID mentorId, CreateMeetingRequest request, Set<UUID> copyTo, Set<UUID> copiedTo) {
		MentorMeetingTargets.Target target = mentorMeetingTargets.resolve(mentorId, request.mentorshipRequestId(),
				request.programId(), request.organizationId());
		UUID organizationId = target.organizationId();
		Optional<Meeting> planned = plannedAt(mentorId, organizationId, request.scheduledAt());
		if (planned.isPresent()) {
			return planned.get();
		}
		Meeting created = createMeeting(request.withParties(organizationId, mentorId), true, mentorId);
		for (UUID otherMentorId : target.otherMentorIds()) {
			if (!copyTo.contains(otherMentorId)
					|| plannedAt(otherMentorId, organizationId, request.scheduledAt()).isPresent()) {
				continue;
			}
			try {
				createMeeting(request.withParties(organizationId, otherMentorId), false, mentorId);
				copiedTo.add(otherMentorId);
			} catch (ConflictException busy) {
				log.warn("Program meeting {} not copied to mentor {}: {}", created.getId(), otherMentorId,
						busy.getMessage());
			}
		}
		return created;
	}

	private Optional<Meeting> plannedAt(UUID mentorId, UUID organizationId, Instant scheduledAt) {
		return meetingRepository.findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(mentorId,
				organizationId, scheduledAt, MeetingStatus.CANCELLED);
	}

	private void notifyCopiedMentors(AppUser creator, Set<UUID> mentorIds, int teamCount, Instant scheduledAt) {
		for (UUID mentorId : mentorIds) {
			AppUser mentor = domainLookupService.requireUser(mentorId);
			notificationService.createAndMail(mentor, NotificationCategory.MEETING_CHANGE,
					Texts.get(mentor, "notification.meetingCopied.title"),
					Texts.get(mentor, "notification.meetingCopied.body", creator.getFullName(), teamCount,
							MeetingSlotTimes.formatForPeople(scheduledAt, mentor.getPreferredLanguage())),
					MENTOR_CALENDAR_HREF);
		}
	}

	/**
	 * A meeting whose startup and mentor the calling service has already settled and checked (an accepted meeting
	 * proposal); no request reaches it, so it checks nobody.
	 */
	@Transactional
	public MeetingResponse createSettled(CreateMeetingRequest request) {
		if (request.organizationId() == null) {
			throw new InvalidRequestException("organizationId is required");
		}
		return MeetingResponse.fromEntity(createMeeting(request, true, null));
	}

	/**
	 * The mentor's own meeting is announced to the team and tied to a mentorship request. Another mentor's copy is
	 * neither: the team already heard, and a copy never opens a mentorship that mentor did not agree to.
	 */
	private Meeting createMeeting(CreateMeetingRequest request, boolean ownMeeting, @Nullable UUID creatorId) {
		AppUser mentor = null;
		if (request.mentorId() != null) {
			mentor = domainLookupService.requireUser(request.mentorId());
			if (!mentor.has(UserRole.MENTOR)) {
				throw new InvalidRequestException("Selected user does not have the MENTOR role");
			}
		}
		Organization organization = domainLookupService.requireOrganization(request.organizationId());
		Meeting meeting = Meeting.fromRequest(request, organization, mentor);
		if (creatorId != null) {
			meeting.setCreatedBy(domainLookupService.requireUser(creatorId));
		}
		if (mentor != null) {
			meeting.setMentorshipRequest(ownMeeting
					? resolveAcceptedMentorship(organization, mentor, request.agenda(),
							requesterOf(request.mentorshipRequestId()))
					: unusedAcceptedRequest(organization, mentor, null).orElse(null));
		}
		if (mentor == null && !isWebAddress(meeting.getMeetLink())) {
			meeting.setMeetLink(null);
		}
		if (mentor == null && anotherTeamUsesItsRoom(meeting)) {
			meeting.setMeetLink(null);
			meeting.setTranscribeRequested(false);
		}
		copyBotDispatchIfSameLink(meeting);
		mentorCalendar.requireFree(meeting);
		transcriptBotCapacity.requireSlot(meeting);
		Meeting saved = meetingRepository.save(meeting);
		if (ownMeeting) {
			notifyOrgMentees(saved);
		}
		if (mentor != null && ownMeeting) {
			documentRequestService.saveTitlesOnMeeting(saved, mentor, request.requestedDocuments());
		}
		return saved;
	}

	/**
	 * A meeting's link opens its room's transcript, report and bot, and no mentor vouches for a team's own meeting. The
	 * meeting is kept without the link rather than refused: the calendar import brings in events in a mentor's room.
	 */
	private boolean anotherTeamUsesItsRoom(Meeting meeting) {
		String room = MeetingRooms.nativeMeetingId(meeting);
		return room != null && meetingRepository.findByMeetLinkContainingIgnoreCase(room).stream()
				.filter(other -> other.getStatus() != MeetingStatus.CANCELLED)
				.filter(other -> room.equalsIgnoreCase(MeetingRooms.nativeMeetingId(other)))
				.anyMatch(other -> !MeetingRooms.sameTeam(meeting, other));
	}

	private void notifyOrgMentees(Meeting meeting) {
		if (meeting.getOrganization() == null) {
			return;
		}
		appUserRepository.findByOrganizationIdOrderByFullNameAsc(meeting.getOrganization().getId()).stream()
				.filter(user -> user.has(UserRole.MENTEE))
				.forEach(mentee -> notificationService.createAndMail(
						mentee,
						NotificationCategory.MEETING_CHANGE,
						Texts.get(mentee, "notification.meetingPlanned.title"),
						Texts.get(mentee, "notification.meetingPlanned.body",
								meeting.getMentor() == null
										? Texts.get(mentee, "notification.yourMentor")
										: meeting.getMentor().getFullName(),
								meeting.getOrganization().getName(),
								meeting.getScheduledAt() == null
										? ""
										: " · " + MeetingSlotTimes.formatForPeople(meeting.getScheduledAt(),
												mentee.getPreferredLanguage())),
						MENTEE_MEETINGS_HREF));
	}

	/**
	 * Whose request the mentor planned the meeting from, so it joins that person's chat and not a teammate's. Null when
	 * they named only the startup, or the person has left it.
	 */
	private @Nullable AppUser requesterOf(@Nullable UUID mentorshipRequestId) {
		if (mentorshipRequestId == null) {
			return null;
		}
		return mentorshipRequestRepository.findById(mentorshipRequestId)
				.filter(MentorshipRequest::isRequesterOnTeam)
				.map(MentorshipRequest::getRequester)
				.orElse(null);
	}

	private MentorshipRequest resolveAcceptedMentorship(
			Organization organization,
			AppUser mentor,
			String agenda,
			@Nullable AppUser namedRequester) {
		Optional<MentorshipRequest> accepted = unusedAcceptedRequest(organization, mentor, namedRequester);
		if (accepted.isPresent()) {
			return accepted.get();
		}

		for (MentorshipRequestStatus open : List.of(
				MentorshipRequestStatus.PENDING,
				MentorshipRequestStatus.MORE_INFO_REQUESTED,
				MentorshipRequestStatus.COUNTER_PROPOSED)) {
			Optional<MentorshipRequest> openRequest = newestRequest(organization, mentor, namedRequester, open);
			if (openRequest.isPresent()
					&& meetingRepository.findLiveByMentorshipRequestId(openRequest.get().getId()).isEmpty()) {
				MentorshipRequest request = openRequest.get();
				request.recordDecision(MentorshipRequestStatus.ACCEPTED, MentorshipRequest.FROM_CALENDAR);
				return mentorshipRequestRepository.saveAndFlush(request);
			}
		}

		AppUser requester = namedRequester != null
				? namedRequester
				: domainLookupService.requireOrganizationMentee(organization.getId());
		MentorshipRequest created = MentorshipRequest.forCalendarMeeting(
				requester, organization, mentor, agenda);
		return mentorshipRequestRepository.saveAndFlush(created);
	}

	private Optional<MentorshipRequest> newestRequest(Organization organization, AppUser mentor,
			@Nullable AppUser requester, MentorshipRequestStatus status) {
		return requester == null
				? mentorshipRequestRepository.findFirstByMentorIdAndOrganizationIdAndStatusOrderByCreatedAtDesc(
						mentor.getId(), organization.getId(), status)
				: mentorshipRequestRepository
						.findFirstByMentorIdAndOrganizationIdAndRequesterIdAndStatusOrderByCreatedAtDesc(
								mentor.getId(), organization.getId(), requester.getId(), status);
	}

	private Optional<MentorshipRequest> unusedAcceptedRequest(Organization organization, AppUser mentor,
			@Nullable AppUser requester) {
		// Waits for a decline of one of these requests running at the same moment, which then drops out below and in
		// the caller's search for an unanswered one.
		mentorshipRequestRepository.lockLive(mentor.getId(), organization.getId());
		return newestRequest(organization, mentor, requester, MentorshipRequestStatus.ACCEPTED)
				.filter(request -> meetingRepository.findLiveByMentorshipRequestId(request.getId()).isEmpty());
	}

	/**
	 * Every copy of the meeting's session, for its mentor or an admin.
	 */
	@Transactional(readOnly = true)
	public List<MeetingResponse> findRoom(UUID meetingId, UUID actorId) {
		Meeting meeting = requireMeeting(meetingId);
		requireMentorOrAdmin(meeting, actorId);
		// requireMentorOrAdmin lets someone who is not this copy's mentor through only as an admin.
		boolean admin = !isMeetingMentor(meeting, actorId);
		// Who cancelled another mentor's copy, and their note, is for that copy's mentor and team.
		return roommates(meeting).stream()
				.map(mate -> admin || isMeetingMentor(mate, actorId)
						? MeetingResponse.fromEntity(mate)
						: MeetingResponse.fromEntity(mate).withoutCancelDetails())
				.toList();
	}

	@Transactional
	public MeetingResponse inviteGuest(UUID meetingId, UUID actorId, InviteMeetingGuestRequest request) {
		if (request.organizationId() == null && request.mentorId() == null) {
			throw new InvalidRequestException("A startup or mentor is required.");
		}
		Meeting source = requireMeeting(meetingId);
		boolean admin = domainLookupService.requireUser(actorId).has(UserRole.ADMIN);
		if (!admin && !isMeetingMentor(source, actorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingMentorOnly"));
		}
		// A mentor who only received a copy would otherwise bring people into someone else's session.
		if (!admin && source.getCreatedBy() != null && !isCreator(source, actorId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingCreatorOnly"));
		}
		if (!admin) {
			requireMayInvite(source, actorId, request);
		}
		Organization organization = request.organizationId() == null
				? source.getOrganization()
				: domainLookupService.requireOrganization(request.organizationId());
		AppUser mentor = request.mentorId() == null
				? source.getMentor()
				: requireMentor(request.mentorId());
		if (mentor != null) {
			Optional<Meeting> existing = meetingRepository
					.findFirstByMentorIdAndOrganizationIdAndScheduledAtAndStatusNot(
							mentor.getId(), organization.getId(), source.getScheduledAt(), MeetingStatus.CANCELLED);
			if (existing.isPresent()) {
				return MeetingResponse.fromEntity(existing.get());
			}
		}
		if (source.getCreatedBy() == null && source.getMentor() != null) {
			// A session from before creators were kept: its mentor becomes it, so they can take every copy back.
			for (Meeting mate : roommates(source)) {
				if (mate.getCreatedBy() == null && isMeetingMentor(mate, source.getMentor().getId())) {
					mate.setCreatedBy(source.getMentor());
				}
			}
		}
		Meeting copy = source.copyFor(organization, mentor);
		copyBotDispatchIfSameLink(copy);
		mentorCalendar.requireFree(copy);
		return MeetingResponse.fromEntity(meetingRepository.save(copy));
	}

	// What the mentor may bring in: a mentor they share a program with, and a startup they may plan a meeting with.
	private void requireMayInvite(Meeting source, UUID mentorId, InviteMeetingGuestRequest request) {
		if (request.mentorId() != null) {
			mentorMeetingTargets.requireGuestMentor(mentorId, request.mentorId());
		}
		UUID organizationId = request.organizationId();
		boolean sameStartup = organizationId == null
				|| (source.getOrganization() != null && organizationId.equals(source.getOrganization().getId()));
		if (!sameStartup) {
			mentorMeetingTargets.resolve(mentorId, null, request.programId(), organizationId);
		}
	}

	/**
	 * An admin removes the session for good, every copy of it: the clean-up of an entry made by mistake. Anyone else
	 * cancels it instead ({@link #cancel}), so the meeting stays on record; this call carries no reason, so it is filed
	 * as {@link MeetingCancelCategory#OTHER}.
	 */
	@Transactional
	public void deleteRoom(UUID meetingId, UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!actor.has(UserRole.ADMIN)) {
			cancel(meetingId, actorId, new CancelMeetingRequest(MeetingCancelCategory.OTHER, null));
			return;
		}
		Meeting meeting = requireMeeting(meetingId);
		List<Meeting> session = roommates(meeting);
		List<Meeting> removed = removable(meeting, session, actor);
		Set<UUID> removedIds = removed.stream().map(Meeting::getId).collect(Collectors.toSet());
		// A team that still meets another mentor of the session has lost nothing, so it is not told.
		Set<UUID> teamsKeepingIt = session.stream()
				.filter(mate -> !removedIds.contains(mate.getId()) && mate.getStatus() == MeetingStatus.SCHEDULED)
				.map(mate -> mate.getOrganization().getId())
				.collect(Collectors.toSet());
		// Before the delete, which takes the link from a meeting to its request with it. A session that was held keeps
		// its requests.
		Instant now = clock.instant();
		List<UUID> upcomingIds = removed.stream().filter(mate -> isUpcoming(mate, now)).map(Meeting::getId).toList();
		List<MentorshipRequest> closedRequests = List.of();
		if (!upcomingIds.isEmpty()) {
			mentorshipRequestRepository.lockByMeetings(upcomingIds);
			closedRequests = requestClosureService.closeUnusedCalendarRequests(upcomingIds);
		}
		meetingRepository.deleteAll(removed);
		notifyRemoved(actor, removed, teamsKeepingIt, closedRequests);
	}

	/**
	 * Cancels a meeting that has not started, for its mentor (every copy they may remove, as {@link #deleteRoom}
	 * does), a member of its team (the team's own copies) or an admin. The rows stay, CANCELLED, with who, when, why
	 * and whether it came in the last 24 hours. A meeting cancelled already is returned as it is, so a second click
	 * tells no one twice; one that has started goes through the held and no-show marks instead. The slot and the
	 * recording bot are free again because both count scheduled meetings only; a bot already in the room is called
	 * back by {@link MeetingTranscriptBotWatchdog}.
	 */
	@Transactional
	public MeetingResponse cancel(UUID meetingId, UUID actorId, CancelMeetingRequest request) {
		AppUser actor = domainLookupService.requireUser(actorId);
		Meeting meeting = requireMeeting(meetingId);
		List<Meeting> session = roommates(meeting);
		List<Meeting> targets = cancellable(meeting, session, actor);
		if (meeting.getStatus() == MeetingStatus.CANCELLED) {
			return MeetingResponse.fromEntity(meeting);
		}
		Instant now = clock.instant();
		requireUpcoming(meeting, now);

		// Read before the guarded updates below clear the persistence context.
		Set<UUID> targetIds = targets.stream().map(Meeting::getId).collect(Collectors.toSet());
		Set<UUID> teamsKeepingIt = session.stream()
				.filter(mate -> !targetIds.contains(mate.getId()) && mate.getStatus() == MeetingStatus.SCHEDULED)
				.map(mate -> mate.getOrganization().getId())
				.collect(Collectors.toSet());
		// Rows are updated in id order, so two cancels of one session lock them alike and cannot deadlock.
		List<CancelledSeat> seats = targets.stream()
				.sorted(Comparator.comparing(Meeting::getId))
				.map(target -> new CancelledSeat(target.getId(),
						target.getMentor() == null ? null : target.getMentor().getId(),
						target.getOrganization().getId(), target.getScheduledAt()))
				.toList();

		// A team that cancels its own meeting keeps the request, to book another time on it. So does another mentor
		// whose copy goes with the session: the request is theirs to close.
		Set<UUID> closingIds = targets.stream()
				.filter(mate -> actor.has(UserRole.ADMIN) || isMeetingMentor(mate, actor.getId()))
				.map(Meeting::getId)
				.collect(Collectors.toSet());
		if (!closingIds.isEmpty()) {
			mentorshipRequestRepository.lockByMeetings(closingIds);
		}

		String note = TextUtils.normalizeOptional(TextUtils.oneLine(request.note()));
		Instant lateBefore = now.plus(LATE_CANCEL_WINDOW);
		List<CancelledSeat> cancelled = seats.stream()
				.filter(seat -> meetingRepository.cancelIfUpcoming(seat.meetingId(), actor, request.category(), note,
						now, lateBefore) == 1)
				.toList();
		Meeting result = requireMeeting(meetingId);
		if (result.getStatus() != MeetingStatus.CANCELLED) {
			// Held or started between the read and the update.
			throw new ConflictException(Texts.forRequest("error.meetingCancelStarted"));
		}
		List<MentorshipRequest> closedRequests = requestClosureService.closeUnusedCalendarRequests(
				cancelled.stream().map(CancelledSeat::meetingId).filter(closingIds::contains).toList());
		notifyCancelled(actor, cancelled, teamsKeepingIt, closedRequests, request.category(), note);
		return MeetingResponse.fromEntity(result);
	}

	private record CancelledSeat(UUID meetingId, @Nullable UUID mentorId, UUID organizationId, Instant scheduledAt) {
	}

	private List<Meeting> cancellable(Meeting meeting, List<Meeting> session, AppUser actor) {
		boolean admin = actor.has(UserRole.ADMIN);
		boolean mentorSide = mayRemove(meeting, actor.getId());
		boolean teamSide = isTeamMember(meeting, actor);
		if (!admin && !mentorSide && !teamSide) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingNotParticipant"));
		}
		return session.stream()
				.filter(mate -> admin || mayRemove(mate, actor.getId()) || (teamSide && isTeamMember(mate, actor)))
				.toList();
	}

	private static void requireUpcoming(Meeting meeting, Instant now) {
		if (!isUpcoming(meeting, now)) {
			throw new ConflictException(Texts.forRequest("error.meetingCancelStarted"));
		}
	}

	private static boolean isUpcoming(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED && meeting.getScheduledAt().isAfter(now);
	}

	// The mentors and teams who lost the meeting, each once; the canceller is not told of their own cancel. A team that
	// keeps another copy hears of it only when its request was closed.
	private void notifyCancelled(AppUser actor, List<CancelledSeat> cancelled, Set<UUID> teamsKeepingIt,
			List<MentorshipRequest> closedRequests, MeetingCancelCategory category, @Nullable String note) {
		Set<UUID> toldMentors = new HashSet<>(Set.of(actor.getId()));
		Set<UUID> toldTeams = new HashSet<>(teamsKeepingIt);
		closedRequests.forEach(request -> toldTeams.remove(request.getOrganization().getId()));
		for (CancelledSeat seat : cancelled) {
			UUID mentorId = seat.mentorId();
			if (mentorId != null && toldMentors.add(mentorId)) {
				tellCancelled(domainLookupService.requireUser(mentorId), actor, seat.scheduledAt(), category, note,
						closedForMentor(closedRequests, mentorId), MENTOR_CALENDAR_HREF);
			}
			if (toldTeams.add(seat.organizationId())) {
				appUserRepository.findByOrganizationIdOrderByFullNameAsc(seat.organizationId()).stream()
						.filter(user -> user.has(UserRole.MENTEE) && !user.getId().equals(actor.getId()))
						.forEach(mentee -> tellCancelled(mentee, actor, seat.scheduledAt(), category, note,
								closedForTeam(closedRequests, seat.organizationId()), MENTEE_MEETINGS_HREF));
			}
		}
	}

	private static boolean closedForMentor(List<MentorshipRequest> closed, UUID mentorId) {
		return closed.stream().anyMatch(request -> request.getMentor().getId().equals(mentorId));
	}

	private static boolean closedForTeam(List<MentorshipRequest> closed, UUID organizationId) {
		return closed.stream().anyMatch(request -> request.getOrganization().getId().equals(organizationId));
	}

	private void tellCancelled(AppUser reader, AppUser actor, Instant at, MeetingCancelCategory category,
			@Nullable String note, boolean requestClosed, String href) {
		String text = Texts.get(reader, "notification.meetingCancelled.body", actor.getFullName(),
				MeetingSlotTimes.formatForPeople(at, reader.getPreferredLanguage()),
				Texts.get(reader, "meeting.cancelCategory." + category.name()));
		if (requestClosed) {
			text += " " + Texts.get(reader, "notification.meetingCancelled.requestClosed");
		}
		// Last, since the notification is clipped and a note can be long.
		if (note != null) {
			text += " " + Texts.get(reader, "notification.meetingCancelled.note", note);
		}
		notificationService.createAndMail(reader, NotificationCategory.MEETING_CHANGE,
				Texts.get(reader, "notification.meetingRemoved.title"), clip(text), href, text);
	}

	private static String clip(String text) {
		return text.length() <= NOTIFICATION_BODY_MAX ? text : text.substring(0, NOTIFICATION_BODY_MAX - 1) + "…";
	}

	/** What {@link #deleteRoom} would remove for this caller, so they can confirm it first; changes nothing. */
	@Transactional(readOnly = true)
	public MeetingRemovalResponse removal(UUID meetingId, UUID actorId) {
		Meeting meeting = requireMeeting(meetingId);
		List<Meeting> removed = removable(meeting, roommates(meeting), domainLookupService.requireUser(actorId));
		return new MeetingRemovalResponse(removed.size(),
				(int) removed.stream().map(mate -> mate.getOrganization().getId()).distinct().count(),
				(int) removed.stream().map(Meeting::getMentor).filter(Objects::nonNull).map(AppUser::getId)
						.distinct().count());
	}

	private List<Meeting> removable(Meeting meeting, List<Meeting> session, AppUser actor) {
		boolean admin = actor.has(UserRole.ADMIN);
		if (!admin && !mayRemove(meeting, actor.getId())) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingMentorOnly"));
		}
		return session.stream()
				.filter(mate -> admin || mayRemove(mate, actor.getId()))
				.toList();
	}

	private static boolean mayRemove(Meeting meeting, UUID userId) {
		return isMeetingMentor(meeting, userId) || isCreator(meeting, userId);
	}

	// Only a meeting still to come is news; one already held or cancelled goes quietly.
	private void notifyRemoved(AppUser actor, List<Meeting> removed, Set<UUID> teamsKeepingIt,
			List<MentorshipRequest> closedRequests) {
		Instant now = Instant.now();
		Set<UUID> toldMentors = new HashSet<>(Set.of(actor.getId()));
		Set<UUID> toldTeams = new HashSet<>(teamsKeepingIt);
		closedRequests.forEach(request -> toldTeams.remove(request.getOrganization().getId()));
		for (Meeting meeting : removed) {
			if (meeting.getStatus() != MeetingStatus.SCHEDULED || !meeting.getScheduledAt().isAfter(now)) {
				continue;
			}
			AppUser mentor = meeting.getMentor();
			if (mentor != null && toldMentors.add(mentor.getId())) {
				tellRemoved(mentor, actor, meeting.getScheduledAt(),
						closedForMentor(closedRequests, mentor.getId()), MENTOR_CALENDAR_HREF);
			}
			if (toldTeams.add(meeting.getOrganization().getId())) {
				appUserRepository.findByOrganizationIdOrderByFullNameAsc(meeting.getOrganization().getId()).stream()
						.filter(user -> user.has(UserRole.MENTEE) && !user.getId().equals(actor.getId()))
						.forEach(mentee -> tellRemoved(mentee, actor, meeting.getScheduledAt(),
								closedForTeam(closedRequests, meeting.getOrganization().getId()),
								MENTEE_MEETINGS_HREF));
			}
		}
	}

	private void tellRemoved(AppUser reader, AppUser actor, Instant at, boolean requestClosed, String href) {
		String text = Texts.get(reader, "notification.meetingRemoved.body", actor.getFullName(),
				MeetingSlotTimes.formatForPeople(at, reader.getPreferredLanguage()));
		if (requestClosed) {
			text += " " + Texts.get(reader, "notification.meetingCancelled.requestClosed");
		}
		notificationService.createAndMail(reader, NotificationCategory.MEETING_CHANGE,
				Texts.get(reader, "notification.meetingRemoved.title"), text, href);
	}

	/**
	 * The meetings of a request's mentor and startup, for the mentor, the startup's team and staff.
	 */
	@Transactional(readOnly = true)
	public List<MeetingResponse> findTimelineForRequest(UUID mentorshipRequestId, UUID actorId) {
		MentorshipRequest request = requireMentorshipRequest(mentorshipRequestId);
		if (!actorId.equals(request.getMentor().getId())
				&& !startupAccessService.isTeamOrStaff(domainLookupService.requireUser(actorId),
						request.getOrganization().getId())) {
			throw new ResourceNotFoundException("Mentorship request not found: " + mentorshipRequestId);
		}
		return meetingRepository
				.findByMentorIdAndOrganizationIdOrderByScheduledAtDesc(
						request.getMentor().getId(), request.getOrganization().getId())
				.stream()
				.map(MeetingResponse::fromEntity)
				.toList();
	}

	@Transactional
	public MeetingResponse logMeeting(UUID mentorshipRequestId, LogMeetingRequest logRequest) {
		// A mentor closing this request at the same moment must not leave a meeting on a declined request.
		mentorshipRequestRepository.lockById(mentorshipRequestId);
		MentorshipRequest request = requireMentorshipRequest(mentorshipRequestId);
		if (request.getStatus() != MentorshipRequestStatus.ACCEPTED) {
			throw new InvalidRequestException("Meetings can only be logged for accepted requests");
		}
		if (!request.getMentor().getId().equals(logRequest.mentorId())) {
			throw new InvalidRequestException("Only the assigned mentor can log a meeting for this request");
		}
		requireStartedIfCompleted(logRequest.status(), logRequest.scheduledAt());
		if (logRequest.status() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingCancelUseAction"));
		}
		Meeting meeting = meetingRepository.findLiveByMentorshipRequestId(request.getId()).orElse(null);
		BotSlot before = meeting == null ? null : BotSlot.of(meeting);
		CalendarSlot calendarBefore = meeting == null ? null : CalendarSlot.of(meeting);
		LiveRecording recording = meeting == null ? null : liveRecording(meeting, logRequest.status());
		if (meeting == null) {
			requireNoLink(logRequest.meetLink());
			meeting = Meeting.forLoggedEntry(
					request,
					logRequest.scheduledAt(),
					logRequest.durationMinutes(),
					logRequest.agenda(),
					logRequest.notes(),
					logRequest.outcomes(),
					logRequest.status(),
					null,
					Boolean.TRUE.equals(logRequest.transcribeRequested()));
		} else {
			// The link is judged against the session the meeting is in now, before it moves.
			if (logRequest.meetLink() != null) {
				addMissingLink(meeting, logRequest.mentorId(), logRequest.meetLink());
			}
			if (logRequest.scheduledAt() != null) {
				if (!logRequest.scheduledAt().equals(meeting.getScheduledAt())) {
					requireRecordingNotHidden(meeting);
					meeting.clearNoShow();
					NotificationReminderService.remindAgainOfNewTime(meeting, logRequest.scheduledAt(),
							clock.instant());
				}
				meeting.leaveSessionIfMoved(logRequest.scheduledAt());
				meeting.setScheduledAt(logRequest.scheduledAt());
			}
			if (logRequest.durationMinutes() != null) {
				meeting.setDurationMinutes(logRequest.durationMinutes());
			}
			if (logRequest.agenda() != null) {
				meeting.setAgenda(TextUtils.normalizeOptional(logRequest.agenda()));
			}
			if (logRequest.notes() != null) {
				meeting.setNotes(TextUtils.normalizeOptional(logRequest.notes()));
			}
			if (logRequest.outcomes() != null) {
				meeting.setOutcomes(TextUtils.normalizeOptional(logRequest.outcomes()));
			}
			if (logRequest.status() != null) {
				meeting.setStatus(logRequest.status());
			}
			if (logRequest.transcribeRequested() != null) {
				meeting.setTranscribeRequested(Boolean.TRUE.equals(logRequest.transcribeRequested()));
			}
		}
		copyBotDispatchIfSameLink(meeting);
		// Only a new time, a reopened meeting or a newly asked-for bot is checked, so editing notes never trips on an
		// older booking.
		if (!CalendarSlot.of(meeting).equals(calendarBefore)) {
			mentorCalendar.requireFree(meeting);
		}
		if (!BotSlot.of(meeting).equals(before)) {
			transcriptBotCapacity.requireSlot(meeting);
		}
		Meeting saved = meetingRepository.saveAndFlush(meeting);
		documentRequestService.copyFromRequestToMeeting(request, saved);
		endWithItsMeetings(recording);
		return MeetingResponse.fromEntity(saved);
	}

	/** For a recorded meeting about to move outside this service: refuses when its new time has no free bot. */
	public void requireTranscriptBotSlot(Meeting meeting, Instant start, Integer durationMinutes) {
		transcriptBotCapacity.requireSlot(meeting, start, durationMinutes);
	}

	private record BotSlot(Instant start, Integer durationMinutes, boolean recorded) {
		static BotSlot of(Meeting meeting) {
			return new BotSlot(meeting.getScheduledAt(), meeting.getDurationMinutes(), meeting.isTranscribeRequested());
		}
	}

	private record CalendarSlot(Instant start, Integer durationMinutes, MeetingStatus status) {
		static CalendarSlot of(Meeting meeting) {
			return new CalendarSlot(meeting.getScheduledAt(), meeting.getDurationMinutes(), meeting.getStatus());
		}
	}

	/**
	 * The meeting's mentor or an admin may change anything. A member of its team may write the notes and outcomes,
	 * mark the bot sent and close the meeting, which is what the team's assistant and summary pages send; the recording
	 * choice and any other status stay the mentor's. The link is Menton's (see {@link #addMissingLink}).
	 */
	@Transactional
	public MeetingResponse update(UUID meetingId, UUID actorId, UpdateMeetingRequest request) {
		Meeting meeting = meetingRepository.findById(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
		requireMayUpdate(meeting, actorId, request);
		requireStartedIfCompleted(request.status(), meeting.getScheduledAt());
		// A cancel needs its category and tells the other side, so it has its own action; and a cancelled meeting
		// stays cancelled, since both sides were told so and a new time is a new booking.
		if (request.status() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingCancelUseAction"));
		}
		if (request.status() != null && meeting.getStatus() == MeetingStatus.CANCELLED) {
			throw new ConflictException(Texts.forRequest("error.meetingCancelled"));
		}
		LiveRecording recording = liveRecording(meeting, request.status());
		// First, so a link the job saved a moment ago is read before anything here is written over it.
		if (request.meetLink() != null) {
			addMissingLink(meeting, actorId, request.meetLink());
		}
		if (request.notes() != null) {
			meeting.setNotes(request.notes());
		}
		if (request.outcomes() != null) {
			meeting.setOutcomes(request.outcomes());
		}
		if (request.status() == MeetingStatus.SCHEDULED && meeting.getStatus() != MeetingStatus.SCHEDULED) {
			meeting.setStatus(MeetingStatus.SCHEDULED);
			mentorCalendar.requireFree(meeting);
		} else if (request.status() != null) {
			meeting.setStatus(request.status());
		}
		if (request.transcribeRequested() != null) {
			boolean wasRecorded = meeting.isTranscribeRequested();
			meeting.setTranscribeRequested(Boolean.TRUE.equals(request.transcribeRequested()));
			if (!wasRecorded) {
				transcriptBotCapacity.requireSlot(meeting);
			}
		}
		if (Boolean.TRUE.equals(request.transcriptBotDispatched())
				|| request.status() == MeetingStatus.COMPLETED) {
			Instant dispatched = meeting.getBotDispatchedAt() == null
					? Instant.now()
					: meeting.getBotDispatchedAt();
			List<Meeting> room = roommates(meeting);
			for (Meeting mate : room) {
				if (mate.getBotDispatchedAt() == null) {
					mate.setBotDispatchedAt(dispatched);
				}
				// A copy someone cancelled stays cancelled; it was never held.
				if (request.status() == MeetingStatus.COMPLETED && mate.getStatus() != MeetingStatus.CANCELLED) {
					mate.setStatus(MeetingStatus.COMPLETED);
				}
			}
			meetingRepository.saveAll(room);
		}
		endWithItsMeetings(recording);
		return MeetingResponse.fromEntity(meetingRepository.saveAndFlush(meeting));
	}

	/** The room a bot is recording and the open copies of the session in it. */
	private record LiveRecording(MeetingUrlParser.Parsed room, Instant startsAt, List<Meeting> meetings) {
	}

	/**
	 * What completing this meeting ends, or null when no bot records it. Read before the save changes anything: the
	 * bot sits in the room of the old link, and {@link #update} marks every completed meeting as sent a bot.
	 */
	private @Nullable LiveRecording liveRecording(Meeting meeting, @Nullable MeetingStatus newStatus) {
		MeetingUrlParser.Parsed room = MeetingUrlParser.tryParse(meeting.getMeetLink()).orElse(null);
		if (newStatus != MeetingStatus.COMPLETED || room == null) {
			return null;
		}
		Instant now = clock.instant();
		List<Meeting> open = roommates(meeting).stream()
				.filter(mate -> mate.getStatus() == MeetingStatus.SCHEDULED && !mate.getScheduledAt().isAfter(now))
				.filter(mate -> room.nativeMeetingId().equalsIgnoreCase(MeetingRooms.nativeMeetingId(mate)))
				.toList();
		boolean recorded = open.stream()
				.anyMatch(mate -> mate.isTranscribeRequested() && mate.getBotDispatchedAt() != null);
		return recorded ? new LiveRecording(room, meeting.getScheduledAt(), open) : null;
	}

	/**
	 * One bot records the whole session, so its other copies end with it, as when the mentor ends the recording. The
	 * bot itself is stopped after the commit ({@link MeetingRecordingService#onCompleted}).
	 */
	private void endWithItsMeetings(@Nullable LiveRecording recording) {
		if (recording == null) {
			return;
		}
		recording.meetings().forEach(mate -> mate.setStatus(MeetingStatus.COMPLETED));
		meetingRepository.saveAll(recording.meetings());
		eventPublisher.publishEvent(new RecordingCompletedEvent(recording.room().platform(),
				recording.room().nativeMeetingId(), recording.startsAt(),
				recording.meetings().stream().map(Meeting::getId).toList()));
	}

	@Transactional
	public List<UUID> markBotStopped(String nativeMeetingId) {
		if (nativeMeetingId == null || nativeMeetingId.isBlank()) {
			return List.of();
		}
		String id = nativeMeetingId.trim();
		Instant now = Instant.now();
		List<Meeting> stopped = meetingRepository
				.findByStatusAndMeetLinkContainingIgnoreCase(MeetingStatus.SCHEDULED, id)
				.stream()
				.filter(meeting -> id.equalsIgnoreCase(nativeMeetingIdOf(meeting)))
				// An ended slot that had a bot is closed too; left SCHEDULED, the watchdog stopped its bot every 30 s.
				.filter(meeting -> isRunningSlot(meeting, now)
						|| (meeting.getBotDispatchedAt() != null && hasEnded(meeting, now)))
				// A bot that leaves in the minutes before the start does not mean the meeting was held.
				.filter(meeting -> !meeting.getScheduledAt().isAfter(now))
				// Its bot was kept out or sent away for lack of consent, so another meeting's bot leaving says
				// nothing about it.
				.filter(meeting -> !consentService.isHidden(meeting)
						&& (meeting.getBotDispatchedAt() != null || !consentService.lacksConsent(meeting)))
				.toList();
		for (Meeting meeting : stopped) {
			meeting.setStatus(MeetingStatus.COMPLETED);
			if (meeting.getBotDispatchedAt() == null) {
				meeting.setBotDispatchedAt(now);
			}
		}
		meetingRepository.saveAll(stopped);
		return stopped.stream().map(Meeting::getId).toList();
	}

	private static @Nullable String nativeMeetingIdOf(Meeting meeting) {
		String meetLink = meeting.getMeetLink();
		if (meetLink == null || meetLink.isBlank()) {
			return null;
		}
		try {
			return MeetingUrlParser.parse(meetLink).nativeMeetingId();
		} catch (RuntimeException unsupportedLink) {
			return null;
		}
	}

	private static boolean hasEnded(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		return start != null && now.isAfter(start.plus(durationOf(meeting)
				+ TranscriptBotConstants.DISPATCH_GRACE_MINUTES, ChronoUnit.MINUTES));
	}

	private static int durationOf(Meeting meeting) {
		return meeting.getDurationMinutes() == null
				? TranscriptBotConstants.DEFAULT_DURATION_MINUTES
				: meeting.getDurationMinutes();
	}

	private static boolean isRunningSlot(Meeting meeting, Instant now) {
		Instant start = meeting.getScheduledAt();
		if (start == null
				|| start.isAfter(now.plus(TranscriptBotConstants.BOT_JOIN_LEAD_MINUTES, ChronoUnit.MINUTES))) {
			return false;
		}
		return !hasEnded(meeting, now);
	}

	@Transactional
	public MeetingFeedbackResponse submitFeedback(
			UUID meetingId, UUID authorId, SubmitMeetingFeedbackRequest request) {
		Meeting meeting = domainLookupService.requireMeeting(meetingId);
		AppUser author = domainLookupService.requireUser(authorId);
		requireMeetingParticipant(meeting, author);
		if (meeting.getStatus() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.feedbackCancelled"));
		}
		// The start, not the end: the mentor evaluates as soon as the meeting is over, which may be early.
		if (meeting.getScheduledAt().isAfter(clock.instant())) {
			throw new InvalidRequestException(Texts.forRequest("error.feedbackTooEarly"));
		}

		if (meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, authorId).isPresent()) {
			throw new ConflictException("Feedback already submitted for this meeting.");
		}

		boolean byMentor = meeting.getMentor() != null && meeting.getMentor().getId().equals(authorId);
		if (byMentor && meeting.getNoShowAt() != null) {
			throw new ConflictException(Texts.forRequest("error.evaluationNoShow"));
		}

		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		feedback.setAuthor(author);
		feedback.setCreatedAt(Instant.now());
		feedback.getRatings().addAll(request.ratings());
		feedback.getBenefits().addAll(request.benefits());

		MeetingFeedbackResponse saved = MeetingFeedbackResponse
				.fromEntity(meetingFeedbackRepository.saveAndFlush(feedback));
		Set<UUID> affected = new HashSet<>(Set.of(authorId));
		if (meeting.getMentor() != null) {
			affected.add(meeting.getMentor().getId());
		}
		eventPublisher.publishEvent(new AchievementsMayChangeEvent(affected));
		return saved;
	}

	/**
	 * The mentor's "Görüşme yapıldı" on a meeting that has started, or its undo. It covers the whole room, so a
	 * group session counts once for the mentor and once for each team in it.
	 */
	@Transactional
	public MeetingResponse confirmHeld(UUID meetingId, UUID mentorId, boolean held) {
		Meeting meeting = requireMeeting(meetingId);
		if (meeting.getMentor() == null || !meeting.getMentor().getId().equals(mentorId)) {
			throw new InvalidRequestException("Only the meeting's mentor can confirm that it was held.");
		}
		if (held && meeting.getStatus() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException("A cancelled meeting cannot be confirmed as held.");
		}
		Instant now = Instant.now();
		if (held && meeting.getScheduledAt().isAfter(now)) {
			throw new InvalidRequestException("A meeting can be confirmed as held only after it starts.");
		}
		// A guest mentor's copy of the session is in the room too, and it is that mentor's to confirm.
		List<Meeting> room = roommates(meeting).stream()
				.filter(mate -> mate.getMentor() != null && mate.getMentor().getId().equals(mentorId))
				.filter(mate -> meeting.getScheduledAt().equals(mate.getScheduledAt()))
				.toList();
		if (held) {
			// Saying it was held takes back "Girişimci katılmadı" for this team; another team's mark in the room stays.
			meeting.clearNoShow();
		}
		for (Meeting mate : room) {
			if (!held) {
				mate.setHeldConfirmedAt(null);
			} else if (mate.getHeldConfirmedAt() == null && !mate.didNotTakePlace()) {
				mate.setHeldConfirmedAt(now);
			}
		}
		meetingRepository.saveAll(room);
		if (held) {
			// The mentees who already left feedback can reach "Aktif Mentee" once the session counts as held.
			Set<UUID> affected = new HashSet<>(Set.of(mentorId));
			meetingFeedbackRepository.findByMeetingIdInAndAuthorRole(room.stream().map(Meeting::getId).toList(),
					UserRole.MENTEE).forEach(item -> affected.add(item.getAuthor().getId()));
			eventPublisher.publishEvent(new AchievementsMayChangeEvent(affected));
		}
		return MeetingResponse.fromEntity(meeting);
	}

	/**
	 * The mentor's "Girişimci katılmadı" on a meeting that has started. Unlike {@link #confirmHeld} it is about this
	 * team only: in a group session the other teams may have come.
	 */
	@Transactional
	public MeetingResponse markNoShow(UUID meetingId, UUID mentorId, @Nullable String note) {
		Meeting meeting = requireOwnMeeting(meetingId, mentorId);
		Instant now = Instant.now();
		if (meeting.getStatus() == MeetingStatus.CANCELLED) {
			throw new InvalidRequestException(Texts.forRequest("error.noShowCancelled"));
		}
		if (meeting.getScheduledAt().isAfter(now)) {
			throw new InvalidRequestException(Texts.forRequest("error.noShowTooEarly"));
		}
		// The mentor's scores describe a meeting that happened; the two must not stand side by side.
		if (meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, mentorId).isPresent()) {
			throw new ConflictException(Texts.forRequest("error.noShowEvaluated"));
		}
		meeting.markNoShow(now, note);
		return MeetingResponse.fromEntity(meetingRepository.saveAndFlush(meeting));
	}

	@Transactional
	public MeetingResponse undoNoShow(UUID meetingId, UUID mentorId) {
		Meeting meeting = requireOwnMeeting(meetingId, mentorId);
		meeting.clearNoShow();
		return MeetingResponse.fromEntity(meetingRepository.saveAndFlush(meeting));
	}

	private Meeting requireOwnMeeting(UUID meetingId, UUID mentorId) {
		Meeting meeting = requireMeeting(meetingId);
		if (meeting.getMentor() == null || !meeting.getMentor().getId().equals(mentorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.noShowOnlyMentor"));
		}
		return meeting;
	}

	@Transactional(readOnly = true)
	public Optional<MeetingFeedbackResponse> findFeedback(UUID meetingId, UUID authorId) {
		return meetingFeedbackRepository.findByMeetingIdAndAuthorId(meetingId, authorId)
				.map(MeetingFeedbackResponse::fromEntity);
	}

	@Transactional(readOnly = true)
	public List<UUID> ratedMeetingIds(List<UUID> meetingIds, UUID authorId) {
		if (meetingIds.size() > MAX_RATED_LOOKUP) {
			throw new InvalidRequestException("Too many meetings in one lookup.");
		}
		if (meetingIds.isEmpty()) {
			return List.of();
		}
		return meetingFeedbackRepository.findByMeetingIdInAndAuthorId(meetingIds, authorId).stream()
				.map(feedback -> feedback.getMeeting().getId())
				.toList();
	}

	private void requireMeetingParticipant(Meeting meeting, AppUser author) {
		boolean isMentor = meeting.getMentor() != null
				&& meeting.getMentor().getId().equals(author.getId());
		boolean isOrganizationMember = author.getOrganization() != null
				&& meeting.getOrganization() != null
				&& author.getOrganization().getId().equals(meeting.getOrganization().getId());
		if (!isMentor && !isOrganizationMember) {
			throw new InvalidRequestException("Only a meeting participant can leave feedback.");
		}
	}

	private MentorshipRequest requireMentorshipRequest(UUID mentorshipRequestId) {
		return mentorshipRequestRepository.findById(mentorshipRequestId)
				.orElseThrow(() -> new ResourceNotFoundException(
						"Mentorship request not found: " + mentorshipRequestId));
	}

	private Meeting requireMeeting(UUID meetingId) {
		return meetingRepository.findById(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
	}

	private AppUser requireMentor(UUID mentorId) {
		AppUser mentor = domainLookupService.requireUser(mentorId);
		if (!mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Selected user does not have the MENTOR role");
		}
		return mentor;
	}

	private List<Meeting> roommates(Meeting meeting) {
		return MeetingRooms.of(meeting, meetingRepository);
	}

	/** Menton makes every meeting's link; an own one is taken only by {@link #addMissingLink} and calendar imports. */
	private static void requireNoLink(@Nullable String requestedLink) {
		if (TextUtils.normalizeOptional(requestedLink) != null) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingLinkMadeByMenton"));
		}
	}

	// An imported event's place may be a street address, which is no link to join by.
	private static boolean isWebAddress(@Nullable String link) {
		if (link == null) {
			return false;
		}
		String lower = link.toLowerCase(Locale.ROOT);
		return lower.startsWith("https://") || lower.startsWith("http://");
	}

	/**
	 * The way out when Menton could not make the link in time: the meeting's mentor or a member of its team adds a
	 * Google Meet link shortly before it starts. It never replaces a link. Every copy of the session gets the same one,
	 * and when Menton's own link arrived meanwhile, that is the one they all keep. An unchanged link is accepted, since
	 * clients send it back with other changes.
	 */
	private void addMissingLink(Meeting meeting, UUID actorId, String requestedLink) {
		String link = TextUtils.normalizeOptional(requestedLink);
		String current = TextUtils.normalizeOptional(meeting.getMeetLink());
		if (Objects.equals(link, current)) {
			return;
		}
		// Admins included: a link opens the room's transcript and recording, so its own people choose it.
		if (!isMeetingMentor(meeting, actorId) && !isTeamMember(meeting, domainLookupService.requireUser(actorId))) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingNotParticipant"));
		}
		if (link == null || current != null) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingLinkMadeByMenton"));
		}
		// The session is looked up by the start, so it must be the stored one, or no row is found and nothing is saved.
		entityManager.refresh(meeting);
		List<Meeting> session = SharedLink.of(meeting).meetings(meetingRepository);
		Set<UUID> ids = session.stream().map(Meeting::getId).collect(Collectors.toSet());
		meetingRepository.lockByIds(ids);
		// A save writes the whole row, so a cancel or a link from while this waited for the lock would be undone.
		session.forEach(entityManager::refresh);
		if (meeting.isInPerson() || meeting.getStatus() != MeetingStatus.SCHEDULED) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingLinkMadeByMenton"));
		}
		if (!MeetingRooms.mayAddLinkAt(meeting, clock.instant())) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingLinkOnlyNearStart"));
		}
		MeetingUrlParser.Parsed room = MeetingUrlParser.tryParse(link).orElseThrow(
				() -> new InvalidRequestException(Texts.forRequest("error.meetingLinkUnsupported")));
		List<Meeting> open = session.stream()
				.filter(mate -> mate.getStatus() == MeetingStatus.SCHEDULED && !mate.isInPerson())
				.toList();
		String agreed = open.stream()
				.map(mate -> TextUtils.normalizeOptional(mate.getMeetLink()))
				.filter(Objects::nonNull)
				.findFirst()
				.orElse(null);
		if (agreed == null) {
			requireUnusedRoom(room.nativeMeetingId(), ids);
			agreed = MeetingUrlParser.canonicalUrl(room);
		}
		for (Meeting mate : open) {
			if (TextUtils.normalizeOptional(mate.getMeetLink()) == null) {
				requireRecordingNotHidden(mate);
				mate.setMeetLink(agreed);
				copyBotDispatchIfSameLink(mate);
			}
		}
		meetingRepository.saveAll(session);
	}

	// A meeting's link opens what was recorded in its room, so the room of any other meeting is refused. Also one of
	// the same mentor: the session's other teams would get into it too.
	private void requireUnusedRoom(String nativeMeetingId, Set<UUID> session) {
		boolean used = meetingRepository.findByMeetLinkContainingIgnoreCase(nativeMeetingId).stream()
				.filter(other -> !session.contains(other.getId()))
				.anyMatch(other -> nativeMeetingId.equalsIgnoreCase(MeetingRooms.nativeMeetingId(other)));
		if (used) {
			throw new ConflictException(Texts.forRequest("error.meetingLinkRoomInUse"));
		}
	}

	/**
	 * What the bot heard is hidden by the meeting's room and time, so moving it would show that under the meeting left
	 * in its place, also when it is hidden only until everyone agrees.
	 */
	static void requireRecordingNotHidden(Meeting meeting) {
		if (meeting.getRecordingWithdrawnAt() != null || meeting.getRecordingBlockedAt() != null) {
			throw new ConflictException(Texts.forRequest("error.recordingHiddenMeetingStays"));
		}
	}

	/**
	 * Only another copy of the same session shares its bot: a mentor's personal room holds next week's meeting too,
	 * and taking last week's dispatch would keep the dispatcher from ever sending that meeting a bot.
	 */
	private void copyBotDispatchIfSameLink(Meeting meeting) {
		String meetLink = meeting.getMeetLink();
		if (meetLink == null || meetLink.isBlank() || meeting.getBotDispatchedAt() != null
				|| meeting.getScheduledAt() == null) {
			return;
		}
		meetingRepository.findByMeetLinkAndScheduledAt(meetLink, meeting.getScheduledAt()).stream()
				.map(Meeting::getBotDispatchedAt)
				.filter(Objects::nonNull)
				.findFirst()
				.ifPresent(meeting::setBotDispatchedAt);
	}

	// A meeting closed before it starts reads as held: it asks for feedback and drops out of the reminders.
	private static void requireStartedIfCompleted(@Nullable MeetingStatus status, Instant scheduledAt) {
		if (status == MeetingStatus.COMPLETED && scheduledAt.isAfter(Instant.now())) {
			throw new InvalidRequestException(Texts.forRequest("error.meetingCompleteTooEarly"));
		}
	}

	private void requireMayUpdate(Meeting meeting, UUID actorId, UpdateMeetingRequest request) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (actor.has(UserRole.ADMIN) || isMeetingMentor(meeting, actorId)) {
			return;
		}
		if (!isTeamMember(meeting, actor)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingNotParticipant"));
		}
		boolean mentorOnlyChange = request.transcribeRequested() != null
				|| (request.status() != null && request.status() != MeetingStatus.COMPLETED);
		if (mentorOnlyChange) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.meetingTeamChangeNotAllowed"));
		}
	}

	private void requireMentorOrAdmin(Meeting meeting, UUID actorId) {
		if (isMeetingMentor(meeting, actorId)) {
			return;
		}
		if (!domainLookupService.requireUser(actorId).has(UserRole.ADMIN)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.meetingMentorOnly"));
		}
	}

	private static boolean isMeetingMentor(Meeting meeting, UUID userId) {
		return meeting.getMentor() != null && meeting.getMentor().getId().equals(userId);
	}

	private static boolean isCreator(Meeting meeting, UUID userId) {
		return meeting.getCreatedBy() != null && meeting.getCreatedBy().getId().equals(userId);
	}

	private static boolean isTeamMember(Meeting meeting, AppUser user) {
		return user.getOrganization() != null
				&& meeting.getOrganization() != null
				&& user.getOrganization().getId().equals(meeting.getOrganization().getId());
	}
}
