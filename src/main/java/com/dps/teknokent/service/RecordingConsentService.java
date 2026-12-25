package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.RecordingConsentKind;
import com.dps.teknokent.domain.RecordingConsentState;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.dto.requests.AnswerRecordingConsentRequest;
import com.dps.teknokent.dto.responses.RecordingConsentMeetingResponse;
import com.dps.teknokent.dto.responses.RecordingConsentResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.RecordingConsent;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.RecordingConsentRepository;
import com.dps.teknokent.util.Texts;

/**
 * The meeting assistant records only when the mentor and every team member said yes, or said they are not coming.
 * No answer counts as a no, and so does a guest without an account, who cannot be asked.
 *
 * <p>The step is off until {@code meeting.transcript-bot.consent-text-version} names the approved text. An answer
 * counts only for that version and for the start it was given for, so a new text or a moved meeting asks again.
 *
 * <p>The provider does not say who is in a call, so someone who opens the Meet link directly is not noticed.
 */
@Service
public class RecordingConsentService {

	/** Code of the 409 for a bot that may not go in because not everyone agreed. */
	public static final String CONSENT_MISSING = "RECORDING_CONSENT_MISSING";

	private static final String MENTOR_HREF = "/mentor-dashboard/calendar";
	private static final String MENTEE_HREF = "/mentorships?tab=active";
	/** Longer than any slot, so a meeting that is on now is still found by its start. */
	private static final int LONGEST_SLOT_HOURS = 24;
	/** Not earlier, so a weekly series does not ask about every one of its meetings at once. */
	private static final int ASK_DAYS_AHEAD = 7;
	private static final Set<RecordingConsentKind> YES_OR_TAKEN_BACK = Set.of(RecordingConsentKind.ACCEPTED,
			RecordingConsentKind.WITHDRAWN, RecordingConsentKind.DECLINED);

	private static final Set<RecordingConsentKind> STILL_OPEN = Set.of(RecordingConsentKind.PENDING,
			RecordingConsentKind.NOT_ATTENDING);

	private final RecordingConsentRepository consentRepository;
	private final MeetingRepository meetingRepository;
	private final AppUserRepository appUserRepository;
	private final AssistantMeetingAccessService accessService;
	private final NotificationService notificationService;
	private final ApplicationEventPublisher eventPublisher;
	private final String textVersion;
	private final Clock clock;

	@Autowired
	public RecordingConsentService(RecordingConsentRepository consentRepository, MeetingRepository meetingRepository,
			AppUserRepository appUserRepository, AssistantMeetingAccessService accessService,
			NotificationService notificationService, ApplicationEventPublisher eventPublisher,
			@Value("${meeting.transcript-bot.consent-text-version:}") String textVersion) {
		this(consentRepository, meetingRepository, appUserRepository, accessService, notificationService,
				eventPublisher, textVersion, Clock.systemUTC());
	}

	RecordingConsentService(RecordingConsentRepository consentRepository, MeetingRepository meetingRepository,
			AppUserRepository appUserRepository, AssistantMeetingAccessService accessService,
			NotificationService notificationService, ApplicationEventPublisher eventPublisher, String textVersion,
			Clock clock) {
		this.consentRepository = consentRepository;
		this.meetingRepository = meetingRepository;
		this.appUserRepository = appUserRepository;
		this.accessService = accessService;
		this.notificationService = notificationService;
		this.eventPublisher = eventPublisher;
		this.textVersion = textVersion.trim();
		this.clock = clock;
	}

	public boolean isOn() {
		return !textVersion.isEmpty();
	}

	/** Whether a bot may have to be taken out of a room; with the step off only for a withdrawal that still holds. */
	public boolean isWatching(Instant now) {
		return isOn() || meetingRepository.existsByRecordingWithdrawnAtAfter(
				now.minus(LONGEST_SLOT_HOURS, ChronoUnit.HOURS));
	}

	/**
	 * Refuses a bot for a room where not everyone agreed. Every send passes here, whoever asks for it. People agree to
	 * one meeting, so their yes lets no bot into the room at another time.
	 */
	@Transactional(readOnly = true)
	public void requireConsent(MeetingUrlParser.Parsed room) {
		Instant now = clock.instant();
		List<Meeting> deciding = decidingMeetings(room.nativeMeetingId(), now);
		if (deciding.stream().anyMatch(this::lacksConsent)) {
			throw new ConflictException(Texts.forRequest("error.recordingConsentMissing"), CONSENT_MISSING);
		}
		if (isOn() && deciding.stream().noneMatch(meeting -> MeetingRooms.withinBotWindow(meeting, now))) {
			throw new ConflictException(Texts.forRequest("error.recordingOutsideMeeting"));
		}
	}

	/** The meetings that keep a bot out of the room now. */
	@Transactional(readOnly = true)
	public List<UUID> blockedMeetings(String nativeMeetingId, Instant now) {
		return decidingMeetings(nativeMeetingId, now).stream()
				.filter(this::lacksConsent)
				.map(Meeting::getId)
				.toList();
	}

	/**
	 * Hides what a bot heard in these meetings until everyone in them agrees. Not once a meeting is over: nobody can
	 * answer for it any more, so what everyone had agreed to would stay hidden for good.
	 */
	@Transactional
	public void hideUntilAllAgree(List<UUID> meetingIds, Instant now) {
		List<UUID> running = meetingRepository.findAllById(meetingIds).stream()
				.filter(meeting -> takesAnswers(meeting, now))
				.map(Meeting::getId)
				.toList();
		if (!running.isEmpty()) {
			meetingRepository.markRecordingBlocked(running, now);
		}
	}

	/**
	 * A bot hears whoever is in the room, so every meeting whose slot is on counts; between slots it is the session the
	 * assistant would show.
	 */
	private List<Meeting> decidingMeetings(String nativeMeetingId, Instant now) {
		List<Meeting> room = accessService.meetingsOn(nativeMeetingId);
		List<Meeting> running = room.stream()
				.filter(meeting -> meeting.getStatus() == MeetingStatus.SCHEDULED)
				.filter(meeting -> !meeting.getScheduledAt().isAfter(now) && !MeetingRooms.slotOver(meeting, now))
				.toList();
		return running.isEmpty() ? accessService.currentSession(room) : running;
	}

	/** What a bot heard in the room's current session stays unread while someone in it does not agree. */
	@Transactional(readOnly = true)
	public boolean hidesCurrentSession(MeetingUrlParser.Parsed room) {
		return accessService.currentSession(accessService.meetingsOn(room.nativeMeetingId())).stream()
				.anyMatch(meeting -> isHidden(meeting)
						|| (meeting.getStatus() == MeetingStatus.SCHEDULED && lacksConsent(meeting)));
	}

	/** Whether the meeting's bot has to wait; for what a bot already heard, ask {@link #isHidden(UUID)}. */
	@Transactional(readOnly = true)
	public boolean lacksConsent(UUID meetingId) {
		return meetingRepository.findById(meetingId).map(this::lacksConsent).orElse(true);
	}

	boolean lacksConsent(Meeting meeting) {
		return isHidden(meeting) || (isOn() && stateOf(session(meeting)) != RecordingConsentState.AGREED);
	}

	@Transactional(readOnly = true)
	public boolean isHidden(UUID meetingId) {
		return meetingRepository.findById(meetingId).map(this::isHidden).orElse(true);
	}

	/**
	 * What the assistant wrote about the meeting is neither shown nor stored. Read from the marks left at the time, so
	 * a new team member or a corrected start does not cost a meeting the notes everyone had agreed to.
	 */
	boolean isHidden(Meeting meeting) {
		return MeetingRooms.of(meeting, meetingRepository).stream()
				.anyMatch(mate -> mate.getRecordingWithdrawnAt() != null || mate.getRecordingBlockedAt() != null);
	}

	/** The upcoming or running meetings with the assistant on, where someone may still have to be asked. */
	@Transactional(readOnly = true)
	public List<UUID> meetingsToAskAbout(Instant now) {
		if (!isOn()) {
			return List.of();
		}
		return meetingRepository.findByTranscribeRequestedTrueAndStatusAndScheduledAtBetween(MeetingStatus.SCHEDULED,
				now.minus(LONGEST_SLOT_HOURS, ChronoUnit.HOURS), now.plus(ASK_DAYS_AHEAD, ChronoUnit.DAYS)).stream()
				.filter(meeting -> !MeetingRooms.slotOver(meeting, now))
				.filter(meeting -> !MeetingRooms.isInAnotherTeamsRoom(meeting, meetingRepository))
				.map(Meeting::getId)
				.toList();
	}

	/** Asks, once each, everyone in the meeting's session who was not asked yet about this start and this text. */
	@Transactional
	public void askWhoWasNotAsked(UUID meetingId) {
		Meeting meeting = meetingRepository.findById(meetingId).orElse(null);
		if (meeting == null) {
			return;
		}
		Session session = session(meeting);
		if (session.isWithdrawn() || session.notAsked().isEmpty()) {
			return;
		}
		for (Seat seat : lockedSession(meeting).notAsked()) {
			save(seat.meeting(), seat.user().getId(), RecordingConsentKind.PENDING, false, false);
			notificationService.createAndMail(seat.user(), NotificationCategory.MEETING_CHANGE,
					Texts.get(seat.user(), "notification.recordingConsentAsked.title"),
					Texts.get(seat.user(), "notification.recordingConsentAsked.body", seat.meeting().getScheduledAt()),
					hrefFor(seat));
		}
	}

	@Transactional(readOnly = true)
	public RecordingConsentResponse find(UUID meetingId, UUID callerId) {
		Meeting meeting = requireMeeting(meetingId);
		Session session = session(meeting);
		requireTakesPart(meetingId, session, callerId);
		return response(meeting, session, callerId);
	}

	/**
	 * The upcoming meetings the caller still has a question open for, soonest first: not answered yet, or said to be
	 * not coming, which has to be asked again should they come after all.
	 */
	@Transactional(readOnly = true)
	public List<RecordingConsentMeetingResponse> findOpen(UUID callerId) {
		if (!isOn()) {
			return List.of();
		}
		Instant now = clock.instant();
		return meetingsWhereCallersLast(callerId, Set.of(RecordingConsentKind.values()), STILL_OPEN)
				.filter(meeting -> takesAnswers(meeting, now))
				.filter(meeting -> {
					Session session = session(meeting);
					return mayAnswer(meeting, session, callerId, now)
							&& session.latest(callerId).map(RecordingConsent::getKind).filter(STILL_OPEN::contains)
									.isPresent()
							&& session.meetings().stream().anyMatch(Meeting::isTranscribeRequested);
				})
				.sorted(Comparator.comparing(Meeting::getScheduledAt))
				.map(meeting -> RecordingConsentMeetingResponse.of(meeting,
						session(meeting).latest(callerId).orElseThrow().getKind()))
				.toList();
	}

	/** The meetings the caller said yes to and can still withdraw from, newest first. */
	@Transactional(readOnly = true)
	public List<RecordingConsentMeetingResponse> findGiven(UUID callerId) {
		return meetingsWhereCallersLast(callerId, YES_OR_TAKEN_BACK, Set.of(RecordingConsentKind.ACCEPTED))
				.filter(meeting -> meeting.getStatus() != MeetingStatus.CANCELLED)
				.sorted(Comparator.comparing(Meeting::getScheduledAt).reversed())
				.map(meeting -> RecordingConsentMeetingResponse.of(meeting, RecordingConsentKind.ACCEPTED))
				.toList();
	}

	/** The meetings where the caller's last step among {@code counted} is one of {@code last}. */
	private Stream<Meeting> meetingsWhereCallersLast(UUID callerId, Set<RecordingConsentKind> counted,
			Set<RecordingConsentKind> last) {
		Map<UUID, RecordingConsentKind> lastByMeeting = new HashMap<>();
		consentRepository.findByUserIdOrderByRecordedAtAsc(callerId).stream()
				.filter(step -> counted.contains(step.getKind()))
				.forEach(step -> lastByMeeting.put(step.getMeetingId(), step.getKind()));
		lastByMeeting.values().retainAll(last);
		return meetingRepository.findAllById(lastByMeeting.keySet()).stream();
	}

	/**
	 * Stores the caller's own answer. A yes can be taken back at any time, also by someone who left the team since and
	 * after the consent step was switched off; every other answer needs the meeting ahead or running.
	 */
	@Transactional
	public RecordingConsentResponse answer(UUID meetingId, UUID callerId, AnswerRecordingConsentRequest request) {
		Meeting meeting = requireMeeting(meetingId);
		Session session = lockedSession(meeting);
		requireTakesPart(meetingId, session, callerId);
		Instant now = clock.instant();
		RecordingConsent before = session.latest(callerId).orElse(null);
		boolean mayAnswer = mayAnswer(meeting, session, callerId, now);
		// A no takes back the yes to this same question; to a new text or a new start it is an answer of its own.
		boolean takesYesBack = request.answer() == RecordingConsentKind.WITHDRAWN
				|| (request.answer() == RecordingConsentKind.DECLINED
						&& (!mayAnswer || (before != null && before.getKind() == RecordingConsentKind.ACCEPTED)));
		if (takesYesBack && session.mayWithdraw(callerId)) {
			withdraw(meeting, session, callerId, now);
			Meeting after = requireMeeting(meetingId);
			return response(after, session(after), callerId);
		}
		if (request.answer() == RecordingConsentKind.WITHDRAWN) {
			throw new InvalidRequestException(Texts.forRequest("error.recordingConsentNothingToWithdraw"));
		}
		if (!mayAnswer) {
			throw new ConflictException(Texts.forRequest("error.recordingConsentClosed"));
		}
		if (!textVersion.equals(request.textVersion())) {
			throw new ConflictException(Texts.forRequest("error.recordingConsentTextChanged"));
		}
		if (request.answer() == RecordingConsentKind.ACCEPTED && !request.noticeRead()) {
			throw new InvalidRequestException(Texts.forRequest("error.recordingConsentNoticeUnread"));
		}
		// "Coming after all" only means something to someone who said they were not.
		boolean pointless = request.answer() == RecordingConsentKind.PENDING
				&& (before == null || before.getKind() != RecordingConsentKind.NOT_ATTENDING);
		boolean same = before != null && before.getKind() == request.answer()
				&& before.isGuestsExpected() == request.guestsExpected();
		if (pointless || same) {
			return response(meeting, session, callerId);
		}
		save(Objects.requireNonNull(session.seats().get(callerId)).meeting(), callerId, request.answer(),
				request.guestsExpected(), request.noticeRead());
		Session after = session(meeting);
		RecordingConsentState state = stateOf(after);
		if (request.answer() == RecordingConsentKind.DECLINED) {
			tellMentors(after, callerId, "notification.recordingConsentDeclined");
		} else if (request.guestsExpected()) {
			tellMentors(after, callerId, "notification.recordingConsentGuest");
		} else if (state == RecordingConsentState.AGREED) {
			tellMentors(after, callerId, "notification.recordingConsentAgreed");
		}
		if (state == RecordingConsentState.AGREED) {
			meetingRepository.clearRecordingBlocked(after.meetingIds());
		} else {
			askBotToLeave(meeting);
			meetingRepository.markRecordingBlocked(after.meetingIds(), now);
		}
		// Read again: the marks above detach everything loaded before them.
		Meeting stored = requireMeeting(meetingId);
		return response(stored, session(stored), callerId);
	}

	private void withdraw(Meeting meeting, Session session, UUID callerId, Instant now) {
		RecordingConsent yes = session.of(callerId).filter(step -> step.getKind() == RecordingConsentKind.ACCEPTED)
				.reduce((first, second) -> second).orElseThrow();
		consentRepository.saveAndFlush(RecordingConsent.of(session.meetingOf(yes), callerId,
				RecordingConsentKind.WITHDRAWN, false, yes.isNoticeRead(), yes.getTextVersion(), now));
		askBotToLeave(meeting);
		tellMentors(session, callerId, "notification.recordingConsentWithdrawn");
		// Before the bot can be in the room nothing was recorded, so a change of mind there stays reversible.
		boolean begun = !now.isBefore(meeting.getScheduledAt()
				.minus(TranscriptBotConstants.BOT_JOIN_LEAD_MINUTES, ChronoUnit.MINUTES));
		if (begun || session.meetings().stream().anyMatch(mate -> mate.getBotDispatchedAt() != null)) {
			meetingRepository.markRecordingWithdrawn(session.meetingIds(), now);
		}
	}

	private void askBotToLeave(Meeting meeting) {
		MeetingUrlParser.tryParse(meeting.getMeetLink()).ifPresent(room -> eventPublisher
				.publishEvent(new RecordingConsentChangedEvent(room.platform(), room.nativeMeetingId())));
	}

	/** A mentor reads the name only of someone they meet: their own team's member, or another mentor. */
	private void tellMentors(Session session, UUID callerId, String key) {
		AppUser caller = appUserRepository.findById(callerId).orElseThrow();
		Map<UUID, Meeting> byMentor = new LinkedHashMap<>();
		for (Meeting mate : session.meetings()) {
			if (mate.getMentor() != null && !mate.getMentor().getId().equals(callerId)) {
				byMentor.putIfAbsent(mate.getMentor().getId(), mate);
			}
		}
		for (Meeting mate : byMentor.values()) {
			AppUser mentor = mate.getMentor();
			String who = knows(session, mentor.getId(), callerId)
					? caller.getFullName()
					: Texts.get(mentor, "notification.recordingConsentSomeone");
			notificationService.createAndMail(mentor, NotificationCategory.MEETING_CHANGE,
					Texts.get(mentor, key + ".title"),
					Texts.get(mentor, key + ".body", who, mate.getScheduledAt()),
					MENTOR_HREF);
		}
	}

	/** Whether the mentor meets this person in the session: the person sits in one of the mentor's own copies. */
	private static boolean knows(Session session, UUID mentorId, UUID personId) {
		Seat seat = session.seats().get(personId);
		return seat != null && session.meetings().stream()
				.filter(mate -> isMentorOf(mate, mentorId))
				.anyMatch(mate -> isMentorOf(mate, personId)
						|| (seat.user().getOrganization() != null
								&& seat.user().getOrganization().getId().equals(mate.getOrganization().getId())));
	}

	private RecordingConsentResponse response(Meeting meeting, Session session, UUID callerId) {
		boolean mentor = session.meetings().stream().anyMatch(mate -> isMentorOf(mate, callerId));
		List<RecordingConsentResponse.Person> people = !mentor
				? List.of()
				: session.seats().values().stream()
						.map(Seat::user)
						.filter(user -> user.getId().equals(callerId) || knows(session, callerId, user.getId()))
						.map(user -> person(user, session.latest(user.getId()).orElse(null)))
						.toList();
		return new RecordingConsentResponse(
				meeting.getId(),
				isOn(),
				textVersion,
				stateOf(session),
				session.expectsGuests(),
				session.latest(callerId).map(RecordingConsent::getKind).orElse(null),
				session.latest(callerId).filter(RecordingConsent::isGuestsExpected).isPresent(),
				mayAnswer(meeting, session, callerId, clock.instant()),
				session.mayWithdraw(callerId),
				people);
	}

	private static RecordingConsentResponse.Person person(AppUser user, @Nullable RecordingConsent answer) {
		if (answer == null) {
			return new RecordingConsentResponse.Person(user.getId(), user.getFullName(), RecordingConsentKind.PENDING,
					false, null);
		}
		return new RecordingConsentResponse.Person(user.getId(), user.getFullName(), answer.getKind(),
				answer.isGuestsExpected(),
				answer.getKind() == RecordingConsentKind.PENDING ? null : answer.getRecordedAt());
	}

	private boolean mayAnswer(Meeting meeting, Session session, UUID callerId, Instant now) {
		return isOn() && session.seats().containsKey(callerId) && takesAnswers(meeting, now)
				&& !session.isWithdrawn();
	}

	private static boolean takesAnswers(Meeting meeting, Instant now) {
		return meeting.getStatus() == MeetingStatus.SCHEDULED && !MeetingRooms.slotOver(meeting, now);
	}

	private static RecordingConsentState stateOf(Session session) {
		if (session.isWithdrawn()) {
			return RecordingConsentState.WITHDRAWN;
		}
		Set<RecordingConsentKind> answers = new HashSet<>();
		for (UUID person : session.seats().keySet()) {
			answers.add(session.latest(person).map(RecordingConsent::getKind).orElse(RecordingConsentKind.PENDING));
		}
		if (session.expectsGuests() || answers.contains(RecordingConsentKind.DECLINED)
				|| answers.contains(RecordingConsentKind.WITHDRAWN)) {
			return RecordingConsentState.REFUSED;
		}
		return answers.contains(RecordingConsentKind.PENDING) || !answers.contains(RecordingConsentKind.ACCEPTED)
				? RecordingConsentState.WAITING
				: RecordingConsentState.AGREED;
	}

	private static void requireTakesPart(UUID meetingId, Session session, UUID callerId) {
		if (!session.seats().containsKey(callerId) && !session.mayWithdraw(callerId)) {
			// As for a meeting that does not exist, so an id tells an outsider nothing.
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}
	}

	private void save(Meeting meeting, UUID userId, RecordingConsentKind kind, boolean guestsExpected,
			boolean noticeRead) {
		consentRepository.saveAndFlush(
				RecordingConsent.of(meeting, userId, kind, guestsExpected, noticeRead, textVersion, clock.instant()));
	}

	private Meeting requireMeeting(UUID meetingId) {
		return meetingRepository.findById(meetingId)
				.orElseThrow(() -> new ResourceNotFoundException("Meeting not found: " + meetingId));
	}

	private static String hrefFor(Seat seat) {
		return isMentorOf(seat.meeting(), seat.user().getId()) ? MENTOR_HREF : MENTEE_HREF;
	}

	private static boolean isMentorOf(Meeting meeting, UUID userId) {
		return meeting.getMentor() != null && meeting.getMentor().getId().equals(userId);
	}

	/** Answers to one session wait for each other, so the last one sees all the others. */
	private Session lockedSession(Meeting meeting) {
		meetingRepository.lockByIds(MeetingRooms.of(meeting, meetingRepository).stream().map(Meeting::getId).toList());
		return session(meeting);
	}

	private Session session(Meeting meeting) {
		List<Meeting> copies = MeetingRooms.of(meeting, meetingRepository).stream()
				.filter(mate -> mate.getId().equals(meeting.getId()) || mate.getStatus() != MeetingStatus.CANCELLED)
				.toList();
		Map<UUID, Seat> seats = new LinkedHashMap<>();
		for (Meeting mate : copies) {
			if (mate.getMentor() != null) {
				seats.putIfAbsent(mate.getMentor().getId(), new Seat(mate.getMentor(), mate));
			}
			// Someone whose account is not approved cannot open Menton, so they can neither be asked nor find the link.
			appUserRepository.findByOrganizationIdOrderByFullNameAsc(mate.getOrganization().getId()).stream()
					.filter(member -> member.getStatus() == UserAccountStatus.APPROVED)
					.forEach(member -> seats.putIfAbsent(member.getId(), new Seat(member, mate)));
		}
		List<UUID> ids = copies.stream().map(Meeting::getId).toList();
		return new Session(copies, seats, consentRepository.findByMeetingIdInOrderByRecordedAtAsc(ids),
				meeting.getScheduledAt(), textVersion);
	}

	private record Seat(AppUser user, Meeting meeting) {
	}

	/** The copies of one session, who sits in them, and every consent step taken for them, oldest first. */
	private record Session(List<Meeting> meetings, Map<UUID, Seat> seats, List<RecordingConsent> steps,
			Instant startsAt, String textVersion) {

		List<UUID> meetingIds() {
			return meetings.stream().map(Meeting::getId).toList();
		}

		List<Seat> notAsked() {
			return seats.values().stream().filter(seat -> latest(seat.user().getId()).isEmpty()).toList();
		}

		Stream<RecordingConsent> of(UUID person) {
			return steps.stream().filter(step -> step.getUserId().equals(person));
		}

		/** The person's answer to this start and the current text. */
		Optional<RecordingConsent> latest(UUID person) {
			return of(person)
					.filter(step -> step.getMeetingStartsAt().equals(startsAt)
							&& step.getTextVersion().equals(textVersion))
					.reduce((first, second) -> second);
		}

		/** A yes to any text or start can be taken back, until it was. */
		boolean mayWithdraw(UUID person) {
			return of(person)
					.map(RecordingConsent::getKind)
					.filter(YES_OR_TAKEN_BACK::contains)
					.reduce((first, second) -> second)
					.filter(kind -> kind == RecordingConsentKind.ACCEPTED)
					.isPresent();
		}

		boolean expectsGuests() {
			return seats.keySet().stream()
					.anyMatch(person -> latest(person).filter(RecordingConsent::isGuestsExpected).isPresent());
		}

		boolean isWithdrawn() {
			return meetings.stream().anyMatch(mate -> mate.getRecordingWithdrawnAt() != null);
		}

		Meeting meetingOf(RecordingConsent step) {
			return meetings.stream()
					.filter(mate -> mate.getId().equals(step.getMeetingId()))
					.findFirst()
					.orElseThrow();
		}
	}
}
