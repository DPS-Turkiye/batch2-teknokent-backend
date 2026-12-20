package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.InstantBookingRefusal;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateInstantBookingRequest;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.dto.responses.MentorInstantBookingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

/**
 * A mentor who turns instant booking on lets startups book one of their open times outright: the meeting is
 * confirmed at once, with no request for the mentor to approve. It is a one-off meeting, not a mentorship, so it
 * takes none of the mentor's mentee places.
 * <p>
 * Everything that closes a mentor to a new request closes them to a booking too: a pause or a full mentee limit
 * (for a startup they do not work with yet) and a week or month their meeting cap has filled. A time is booked at
 * least a day ahead, and a startup holds one upcoming booking with the same mentor at a time. The mentor or the
 * startup cancels one like any other meeting, which opens the time again.
 */
@Service
public class InstantBookingService {

	private static final String MENTOR_CALENDAR_HREF = "/mentor-dashboard/calendar";
	private static final String MENTEE_MEETINGS_HREF = "/mentorships?tab=active";

	private final MentorProfileRepository mentorProfileRepository;
	private final MentorAvailabilitySlotRepository slotRepository;
	private final MeetingRepository meetingRepository;
	private final ProgramRepository programRepository;
	private final AppUserRepository appUserRepository;
	private final DomainLookupService domainLookupService;
	private final MenteeProgramService menteeProgramService;
	private final MentorIntakeService mentorIntakeService;
	private final MentorMeetingCapService mentorMeetingCapService;
	private final MentorCalendarGuard mentorCalendar;
	private final NotificationService notificationService;
	private final MailService mailService;
	private final NotificationPreferenceService notificationPreferenceService;
	private final Clock clock;

	@Autowired
	public InstantBookingService(MentorProfileRepository mentorProfileRepository,
			MentorAvailabilitySlotRepository slotRepository, MeetingRepository meetingRepository,
			ProgramRepository programRepository, AppUserRepository appUserRepository,
			DomainLookupService domainLookupService,
			MenteeProgramService menteeProgramService, MentorIntakeService mentorIntakeService,
			MentorMeetingCapService mentorMeetingCapService, MentorCalendarGuard mentorCalendar,
			NotificationService notificationService, MailService mailService,
			NotificationPreferenceService notificationPreferenceService) {
		this(mentorProfileRepository, slotRepository, meetingRepository, programRepository, appUserRepository,
				domainLookupService, menteeProgramService, mentorIntakeService, mentorMeetingCapService, mentorCalendar,
				notificationService, mailService, notificationPreferenceService, Clock.systemUTC());
	}

	InstantBookingService(MentorProfileRepository mentorProfileRepository,
			MentorAvailabilitySlotRepository slotRepository, MeetingRepository meetingRepository,
			ProgramRepository programRepository, AppUserRepository appUserRepository,
			DomainLookupService domainLookupService,
			MenteeProgramService menteeProgramService, MentorIntakeService mentorIntakeService,
			MentorMeetingCapService mentorMeetingCapService, MentorCalendarGuard mentorCalendar,
			NotificationService notificationService, MailService mailService,
			NotificationPreferenceService notificationPreferenceService, Clock clock) {
		this.mentorProfileRepository = mentorProfileRepository;
		this.slotRepository = slotRepository;
		this.meetingRepository = meetingRepository;
		this.programRepository = programRepository;
		this.appUserRepository = appUserRepository;
		this.domainLookupService = domainLookupService;
		this.menteeProgramService = menteeProgramService;
		this.mentorIntakeService = mentorIntakeService;
		this.mentorMeetingCapService = mentorMeetingCapService;
		this.mentorCalendar = mentorCalendar;
		this.notificationService = notificationService;
		this.mailService = mailService;
		this.notificationPreferenceService = notificationPreferenceService;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public MentorInstantBookingResponse find(UUID mentorId) {
		return new MentorInstantBookingResponse(requireProfile(mentorId).isInstantBooking());
	}

	/** Turns the mentor's instant booking on or off. Bookings already made stay, and so do requests waiting. */
	@Transactional
	public MentorInstantBookingResponse update(UUID mentorId, boolean enabled) {
		MentorProfile profile = requireProfile(mentorId);
		profile.setInstantBooking(enabled);
		return new MentorInstantBookingResponse(mentorProfileRepository.save(profile).isInstantBooking());
	}

	/**
	 * Books one of the mentor's open times for the caller's startup, tells the mentor as a new request would and tells
	 * the caller's teammates. The caller is a member of an approved startup that may ask this mentor.
	 */
	@Transactional
	public MeetingResponse book(UUID actorId, UUID mentorId, CreateInstantBookingRequest request) {
		AppUser booker = domainLookupService.requireUser(actorId);
		Organization startup = booker.getOrganization();
		if (!booker.has(UserRole.MENTEE) || startup == null) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.instantBookingOwnStartup"));
		}
		if (startup.getApprovalStatus() != UserAccountStatus.APPROVED) {
			throw new InvalidRequestException(Texts.forRequest("error.startupNotApproved"));
		}
		// Missing, not approved and not a mentor answer alike, as on the mentor's profile.
		MentorProfile profile = mentorProfileRepository.findOneById(mentorId)
				.filter(found -> found.getUser().getStatus() == UserAccountStatus.APPROVED)
				.filter(found -> found.getUser().has(UserRole.MENTOR))
				.orElseThrow(() -> new ResourceNotFoundException("Mentor not found: " + mentorId));
		// An account that mentors and is also in a startup may not book its own open times.
		if (profile.getUser().getId().equals(booker.getId())) {
			throw new InvalidRequestException(Texts.forRequest("error.instantBookingSelf"));
		}
		if (!profile.isInstantBooking()) {
			throw refusal(InstantBookingRefusal.OFF);
		}
		Optional<UUID> programId = menteeProgramService.programOf(startup);
		if (programId.isPresent()
				&& !menteeProgramService.acceptedMentorIds(programId.get()).contains(mentorId)) {
			throw new InvalidRequestException(Texts.forRequest("error.mentorOutsideProgram"));
		}
		mentorIntakeService.requireOpen(mentorId, startup, programId);

		MentorAvailabilitySlot slot = slotRepository.findById(request.slotId())
				.filter(found -> found.getMentor().getId().equals(mentorId))
				.orElseThrow(() -> new ResourceNotFoundException("Availability slot not found: " + request.slotId()));
		Instant now = clock.instant();
		if (slot.getStartsAt().isBefore(now.plus(MeetingSlotTimes.INSTANT_BOOKING_LEAD))) {
			InstantBookingRefusal tooSoon = InstantBookingRefusal.TOO_SOON;
			throw new InvalidRequestException(Texts.forRequest(tooSoon.messageKey()), tooSoon.errorCode());
		}

		AppUser mentor = profile.getUser();
		Meeting meeting = Meeting.forInstantBooking(startup, mentor, slot, request.topic(), request.note());
		// Locks the mentor's row until this transaction ends, so the checks below see every booking made before:
		// two of a team's members booking at once cannot both pass the one-at-a-time rule or the cap.
		mentorCalendar.requireFree(meeting);
		if (meetingRepository.existsByMentorIdAndOrganizationIdAndInstantBookingTrueAndStatusAndScheduledAtAfter(
				mentorId, startup.getId(), MeetingStatus.SCHEDULED, now)) {
			throw refusal(InstantBookingRefusal.ALREADY_HELD);
		}
		mentorMeetingCapService.requireRoom(mentorId, List.of(slot.getStartsAt()));
		Meeting saved = meetingRepository.saveAndFlush(meeting);
		tellMentor(mentor, booker, saved, programId);
		tellTeammates(booker, mentor, saved);
		return MeetingResponse.fromEntity(saved);
	}

	/** The bell and the e-mail of a new request, with the team, the program, the time and the startup's note. */
	private void tellMentor(AppUser mentor, AppUser booker, Meeting meeting, Optional<UUID> programId) {
		String title = Texts.get(mentor, "notification.instantBooking.title");
		String body = Texts.get(mentor, "notification.instantBooking.body", booker.getFullName(),
				meeting.getScheduledAt(), meeting.getAgenda());
		notificationService.create(mentor, title, body, MENTOR_CALENDAR_HREF);
		mailService.sendAfterCommit(
				mentor.getEmail(),
				title,
				Texts.get(mentor, "mail.instantBooking.body", mentor.getFullName(), body,
						mailService.link(MENTOR_CALENDAR_HREF), details(mentor, meeting, programId)),
				null,
				() -> notificationPreferenceService.allowsEmail(mentor.getId(), NotificationCategory.GENERAL),
				NotificationMailer.NOTIFICATION_SETTINGS_PATH);
	}

	/**
	 * The bell and the e-mail to the startup's other approved members, each once: a teammate booked this mentor, at
	 * this time. The booker has the page's own confirmation, and a mentor who is also in the startup has the mentor's
	 * notice.
	 */
	private void tellTeammates(AppUser booker, AppUser mentor, Meeting meeting) {
		Set<UUID> told = new HashSet<>(Set.of(booker.getId(), mentor.getId()));
		appUserRepository.findByOrganizationIdOrderByFullNameAsc(meeting.getOrganization().getId()).stream()
				.filter(member -> member.getStatus() == UserAccountStatus.APPROVED && member.has(UserRole.MENTEE))
				.filter(member -> told.add(member.getId()))
				.forEach(member -> notificationService.createAndMail(member, NotificationCategory.MEETING_CHANGE,
						Texts.get(member, "notification.instantBookingTeammate.title"),
						Texts.get(member, "notification.instantBookingTeammate.body", booker.getFullName(),
								mentor.getFullName(),
								MeetingSlotTimes.formatForPeople(meeting.getScheduledAt(),
										member.getPreferredLanguage()),
								meeting.getAgenda()),
						MENTEE_MEETINGS_HREF));
	}

	/** One line each for the team, the program, the time and the note, ending in a blank line. */
	private String details(AppUser reader, Meeting meeting, Optional<UUID> programId) {
		List<String> lines = new ArrayList<>();
		String team = Organization.visibleName(meeting.getOrganization());
		if (team != null && !team.isBlank()) {
			lines.add(Texts.get(reader, "mail.newRequest.team", team.trim()));
		}
		programId.flatMap(programRepository::findById)
				.map(Program::getName)
				.filter(name -> !name.isBlank())
				.ifPresent(name -> lines.add(Texts.get(reader, "mail.newRequest.program", name.trim())));
		lines.add(Texts.get(reader, "mail.instantBooking.time", meeting.getScheduledAt()));
		lines.add(Texts.get(reader, "mail.instantBooking.note", meeting.getBookingNote()));
		return String.join("\n", lines) + "\n\n";
	}

	private static ConflictException refusal(InstantBookingRefusal refusal) {
		return new ConflictException(Texts.forRequest(refusal.messageKey()), refusal.errorCode());
	}

	private MentorProfile requireProfile(UUID mentorId) {
		return mentorProfileRepository.findOneById(mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor profile not found: " + mentorId));
	}
}
