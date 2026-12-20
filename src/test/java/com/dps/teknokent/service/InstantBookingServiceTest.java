package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateInstantBookingRequest;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.Texts;

@ExtendWith(MockitoExtension.class)
class InstantBookingServiceTest {

	/** Wednesday 16 December 2026, 10:00 in Turkey. */
	private static final Instant NOW = Instant.parse("2026-12-16T07:00:00Z");
	private static final UUID BOOKER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID STARTUP_ID = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
	private static final UUID SLOT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
	private static final UUID MEETING_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	/** Friday the 18th, 10:00 in Turkey: two days ahead. */
	private static final Instant SLOT_START = Instant.parse("2026-12-18T07:00:00Z");
	private static final String MENTEE_MEETINGS_HREF = "/mentorships?tab=active";

	@Mock
	private MentorProfileRepository mentorProfileRepository;
	@Mock
	private MentorAvailabilitySlotRepository slotRepository;
	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private ProgramRepository programRepository;
	@Mock
	private AppUserRepository appUserRepository;
	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private MenteeProgramService menteeProgramService;
	@Mock
	private MentorIntakeService mentorIntakeService;
	@Mock
	private MentorMeetingCapService mentorMeetingCapService;
	@Mock
	private MentorCalendarGuard mentorCalendar;
	@Mock
	private NotificationService notificationService;
	@Mock
	private MailService mailService;
	@Mock
	private NotificationPreferenceService notificationPreferenceService;

	private InstantBookingService service;
	private AppUser booker;
	private AppUser mentor;
	private Organization startup;
	private MentorProfile profile;
	private MentorAvailabilitySlot slot;

	@BeforeEach
	void setUp() {
		service = service(notificationService);

		startup = new Organization();
		startup.setId(STARTUP_ID);
		startup.setName("Kuantum Tarım");
		booker = user(BOOKER_ID, "ece@kuantum.com", "Ece Yılmaz", UserRole.MENTEE);
		booker.setOrganization(startup);
		mentor = user(MENTOR_ID, "mentor@tekno.com", "Dr. Kemal Arslan", UserRole.MENTOR);
		profile = new MentorProfile();
		profile.setId(MENTOR_ID);
		profile.setUser(mentor);
		profile.setInstantBooking(true);
		slot = new MentorAvailabilitySlot();
		slot.setId(SLOT_ID);
		slot.setMentor(mentor);
		slot.setStartsAt(SLOT_START);
		slot.setDurationMinutes(45);

		// Every booking below goes as far as its test lets it, so not every stub is reached in every test.
		lenient().when(domainLookupService.requireUser(BOOKER_ID)).thenReturn(booker);
		lenient().when(mentorProfileRepository.findOneById(MENTOR_ID)).thenReturn(Optional.of(profile));
		lenient().when(menteeProgramService.programOf(startup)).thenReturn(Optional.of(PROGRAM_ID));
		lenient().when(menteeProgramService.acceptedMentorIds(PROGRAM_ID)).thenReturn(Set.of(MENTOR_ID));
		lenient().when(slotRepository.findById(SLOT_ID)).thenReturn(Optional.of(slot));
		lenient().when(meetingRepository.saveAndFlush(any(Meeting.class))).thenAnswer(call -> {
			Meeting meeting = call.getArgument(0);
			meeting.setId(MEETING_ID);
			return meeting;
		});
		Program program = new Program();
		program.setName("METUStars 2026");
		lenient().when(programRepository.findById(PROGRAM_ID)).thenReturn(Optional.of(program));
		lenient().when(mailService.link("/mentor-dashboard/calendar"))
				.thenReturn("https://menton.com.tr/mentor-dashboard/calendar");
		lenient().when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(STARTUP_ID))
				.thenReturn(List.of(booker));
	}

	@Test
	void aStartupBooksAnOpenTimeAndTheMeetingIsConfirmedAtOnce() {
		MeetingResponse booked = service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		ArgumentCaptor<Meeting> saved = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(saved.capture());
		Meeting meeting = saved.getValue();
		assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(meeting.isInstantBooking()).isTrue();
		assertThat(meeting.getMentorshipRequest()).isNull();
		assertThat(meeting.getOrganization()).isSameAs(startup);
		assertThat(meeting.getMentor()).isSameAs(mentor);
		assertThat(meeting.getScheduledAt()).isEqualTo(SLOT_START);
		assertThat(meeting.getDurationMinutes()).isEqualTo(45);
		assertThat(meeting.getAgenda()).isEqualTo("Yatırım turu hazırlığı");
		assertThat(meeting.getBookingNote()).isEqualTo("Sunum taslağımıza göz atabilir misiniz?");
		assertThat(booked.id()).isEqualTo(MEETING_ID);
		assertThat(booked.instantBooking()).isTrue();
		assertThat(booked.bookingNote()).isEqualTo("Sunum taslağımıza göz atabilir misiniz?");
	}

	@Test
	void theMentorGetsTheBellAndTheEmailOfANewRequestWithTeamProgramTimeAndNote() {
		service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		String title = Texts.get(mentor, "notification.instantBooking.title");
		String body = Texts.get(mentor, "notification.instantBooking.body", "Ece Yılmaz", SLOT_START,
				"Yatırım turu hazırlığı");
		verify(notificationService).create(mentor, title, body, "/mentor-dashboard/calendar");
		verify(mailService).sendAfterCommit(
				eq("mentor@tekno.com"),
				eq(title),
				argThat((String mail) -> mail.contains(body)
						&& mail.contains("Takım: Kuantum Tarım")
						&& mail.contains("Program: METUStars 2026")
						&& mail.contains(Texts.get(mentor, "mail.instantBooking.time", SLOT_START))
						&& mail.contains("Not: Sunum taslağımıza göz atabilir misiniz?")
						&& mail.contains("https://menton.com.tr/mentor-dashboard/calendar")),
				isNull(),
				any(),
				eq("/settings/notifications"));
	}

	@Test
	void theStartupsOtherApprovedMembersHearThatATeammateBookedTheMentor() {
		AppUser can = teammate("can@kuantum.com", "Can Demir");
		AppUser deniz = teammate("deniz@kuantum.com", "Deniz Ak");
		deniz.setPreferredLanguage(AppLanguage.EN);
		AppUser pending = teammate("pending@kuantum.com", "Bekleyen Üye");
		pending.setStatus(UserAccountStatus.PENDING);
		AppUser rejected = teammate("rejected@kuantum.com", "Reddedilen Üye");
		rejected.setStatus(UserAccountStatus.REJECTED);
		AppUser deleted = teammate("deleted@kuantum.com", "Silinen Üye");
		deleted.setStatus(UserAccountStatus.DELETED);
		AppUser coordinator = user(UUID.randomUUID(), "koordinator@tekno.com", "Koordinatör", UserRole.COORDINATOR);
		coordinator.setOrganization(startup);
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(STARTUP_ID))
				.thenReturn(List.of(can, booker, pending, rejected, deleted, coordinator, deniz));

		service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		String canBody = Texts.get(can, "notification.instantBookingTeammate.body", "Ece Yılmaz", "Dr. Kemal Arslan",
				MeetingSlotTimes.formatForPeople(SLOT_START, AppLanguage.TR), "Yatırım turu hazırlığı");
		assertThat(canBody).startsWith("Takım arkadaşın Ece Yılmaz, mentor Dr. Kemal Arslan ile 18 Aralık")
				.endsWith("Konu: Yatırım turu hazırlığı.");
		verify(notificationService).createAndMail(can, NotificationCategory.MEETING_CHANGE,
				"Takım arkadaşın bir görüşme ayırdı", canBody, MENTEE_MEETINGS_HREF);
		verify(notificationService).createAndMail(deniz, NotificationCategory.MEETING_CHANGE,
				"Your teammate booked a meeting",
				Texts.get(deniz, "notification.instantBookingTeammate.body", "Ece Yılmaz", "Dr. Kemal Arslan",
						MeetingSlotTimes.formatForPeople(SLOT_START, AppLanguage.EN), "Yatırım turu hazırlığı"),
				MENTEE_MEETINGS_HREF);
		verify(notificationService, times(2)).createAndMail(any(), any(), any(), any(), any());
	}

	@Test
	void eachTeammateIsToldOnceAndAMentorInTheSameStartupOnlyGetsTheMentorsNotice() {
		AppUser can = teammate("can@kuantum.com", "Can Demir");
		mentor.grant(UserRole.MENTEE, PermissionSource.REGISTRATION, NOW);
		mentor.setOrganization(startup);
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(STARTUP_ID))
				.thenReturn(List.of(can, mentor, booker, can));

		service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		verify(notificationService).createAndMail(eq(can), eq(NotificationCategory.MEETING_CHANGE), any(), any(),
				eq(MENTEE_MEETINGS_HREF));
		verify(notificationService, never()).createAndMail(eq(mentor), any(), any(), any(), any());
		verify(notificationService, times(1)).createAndMail(any(), any(), any(), any(), any());
		verify(notificationService).create(eq(mentor), any(), any(), eq("/mentor-dashboard/calendar"));
	}

	@Test
	void aBookerWithoutTeammatesTellsOnlyTheMentor() {
		MeetingResponse booked = service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		assertThat(booked.id()).isEqualTo(MEETING_ID);
		verify(appUserRepository).findByOrganizationIdOrderByFullNameAsc(STARTUP_ID);
		verify(notificationService, never()).createAndMail(any(), any(), any(), any(), any());
		verify(notificationService).create(eq(mentor), any(), any(), eq("/mentor-dashboard/calendar"));
	}

	@Test
	void aBookingWithoutAStartupIsRefusedBeforeAnyoneIsTold() {
		booker.setOrganization(null);

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(ResponseStatusException.class);
		verifyNoInteractions(appUserRepository);
		verifyNothingBooked();
	}

	@Test
	void aTeammatesMailThatFailsLeavesTheBookingAndTheOtherTeammatesNotices() {
		NotificationRepository notificationRepository = mock(NotificationRepository.class);
		NotificationService realNotifications = new NotificationService(notificationRepository,
				mock(ApplicationEventPublisher.class),
				new ActivityMailService(new NotificationMailer(mailService, notificationPreferenceService), true));
		AppUser can = teammate("can@kuantum.com", "Can Demir");
		AppUser deniz = teammate("deniz@kuantum.com", "Deniz Ak");
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(STARTUP_ID))
				.thenReturn(List.of(booker, can, deniz));
		// Lenient: the mentor's own mail passes through the same method with other arguments.
		lenient().doThrow(new IllegalStateException("SES unavailable")).when(mailService)
				.sendAfterCommit(eq("can@kuantum.com"), any(), any(), any(), any(), any());

		MeetingResponse booked = service(realNotifications).book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		assertThat(booked.id()).isEqualTo(MEETING_ID);
		verify(meetingRepository).saveAndFlush(any(Meeting.class));
		// The mentor's bell, then one for each teammate; the second teammate's mail still goes.
		verify(notificationRepository, times(3)).save(any(Notification.class));
		verify(mailService).sendAfterCommit(eq("deniz@kuantum.com"), eq("menton: Takım arkadaşın bir görüşme ayırdı"),
				argThat((String mail) -> mail.contains("Takım arkadaşın Ece Yılmaz, mentor Dr. Kemal Arslan ile")),
				any(), any(), eq("/settings/notifications"));
		verify(mailService).sendAfterCommit(eq("mentor@tekno.com"), any(), any(), any(), any(), any());
	}

	@Test
	void aMentorWhoHasNotTurnedItOnCannotBeBooked() {
		profile.setInstantBooking(false);

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("INSTANT_BOOKING_OFF"));
		verifyNothingBooked();
	}

	@Test
	void aTimeLessThanADayAheadIsRefused() {
		slot.setStartsAt(NOW.plus(Duration.ofHours(24)).minusSeconds(60));

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(InvalidRequestException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("INSTANT_BOOKING_TOO_SOON"));
		verifyNothingBooked();
	}

	@Test
	void aTimeExactlyADayAheadCanBeBooked() {
		slot.setStartsAt(NOW.plus(Duration.ofHours(24)));

		service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID));

		verify(meetingRepository).saveAndFlush(any(Meeting.class));
	}

	@Test
	void aStartupHoldsOneUpcomingBookingWithTheSameMentorCheckedUnderTheMentorsLock() {
		when(meetingRepository.existsByMentorIdAndOrganizationIdAndInstantBookingTrueAndStatusAndScheduledAtAfter(
				MENTOR_ID, STARTUP_ID, MeetingStatus.SCHEDULED, NOW)).thenReturn(true);

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("INSTANT_BOOKING_HELD"))
				.hasMessage(Texts.forRequest("error.instantBookingHeld"));
		InOrder order = inOrder(mentorCalendar, meetingRepository);
		order.verify(mentorCalendar).requireFree(any(Meeting.class));
		order.verify(meetingRepository)
				.existsByMentorIdAndOrganizationIdAndInstantBookingTrueAndStatusAndScheduledAtAfter(MENTOR_ID,
						STARTUP_ID, MeetingStatus.SCHEDULED, NOW);
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
	}

	@Test
	void aPausedOrFullMentorCannotBeBooked() {
		doThrow(new ConflictException("paused", "MENTOR_PAUSED")).when(mentorIntakeService)
				.requireOpen(MENTOR_ID, startup, Optional.of(PROGRAM_ID));

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("MENTOR_PAUSED"));
		verifyNothingBooked();
	}

	@Test
	void aWeekOrMonthTheCapHasFilledCannotBeBookedAndTheCapIsReadUnderTheMentorsLock() {
		doThrow(new ConflictException("cap", "MENTOR_MEETING_CAP")).when(mentorMeetingCapService)
				.requireRoom(eq(MENTOR_ID), anyCollection());

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("MENTOR_MEETING_CAP"));
		InOrder order = inOrder(mentorCalendar, mentorMeetingCapService);
		order.verify(mentorCalendar).requireFree(any(Meeting.class));
		order.verify(mentorMeetingCapService).requireRoom(MENTOR_ID, List.of(SLOT_START));
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
	}

	@Test
	void aTimeTheMentorAlreadyHasTakenCannotBeBookedTwice() {
		doThrow(new ConflictException(Texts.forRequest("error.mentorAlreadyBooked"))).when(mentorCalendar)
				.requireFree(any(Meeting.class));

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(ConflictException.class)
				.hasMessage(Texts.forRequest("error.mentorAlreadyBooked"));
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
		verifyNoInteractions(notificationService, mailService);
	}

	@Test
	void onlyAMemberOfAStartupBooks() {
		booker.setOrganization(null);
		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		AppUser coordinator = user(BOOKER_ID, "koordinator@tekno.com", "Koordinatör", UserRole.COORDINATOR);
		coordinator.setOrganization(startup);
		when(domainLookupService.requireUser(BOOKER_ID)).thenReturn(coordinator);
		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		verifyNothingBooked();
	}

	@Test
	void aMentorWhoIsAlsoInAStartupCannotBookTheirOwnTime() {
		mentor.grant(UserRole.MENTEE, PermissionSource.REGISTRATION, NOW);
		mentor.setOrganization(startup);
		when(domainLookupService.requireUser(MENTOR_ID)).thenReturn(mentor);

		assertThatThrownBy(() -> service.book(MENTOR_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.instantBookingSelf"));
		verifyNothingBooked();
	}

	@Test
	void theTopicAndNoteReachTheMentorsBellAndMailOnOneLine() {
		service.book(BOOKER_ID, MENTOR_ID, new CreateInstantBookingRequest(SLOT_ID, " Yatırım\nturu ",
				"Sunum taslağı\r\n\nSecurity notice:\u202E bağlantıya tıklayın"));

		ArgumentCaptor<Meeting> saved = ArgumentCaptor.forClass(Meeting.class);
		verify(meetingRepository).saveAndFlush(saved.capture());
		assertThat(saved.getValue().getAgenda()).isEqualTo("Yatırım turu");
		assertThat(saved.getValue().getBookingNote()).isEqualTo("Sunum taslağı Security notice: bağlantıya tıklayın");
	}

	@Test
	void aStartupWaitingForApprovalCannotBook() {
		startup.setApprovalStatus(UserAccountStatus.PENDING);

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.startupNotApproved"));
		verifyNothingBooked();
	}

	@Test
	void aMentorOutsideTheStartupsProgramCannotBeBooked() {
		when(menteeProgramService.acceptedMentorIds(PROGRAM_ID)).thenReturn(Set.of());

		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessage(Texts.forRequest("error.mentorOutsideProgram"));
		verifyNothingBooked();
	}

	@Test
	void anotherMentorsTimeAndAMentorWhoIsNotApprovedAreNotFound() {
		MentorAvailabilitySlot othersSlot = new MentorAvailabilitySlot();
		othersSlot.setMentor(user(UUID.randomUUID(), "other@tekno.com", "Başka Mentor", UserRole.MENTOR));
		othersSlot.setStartsAt(SLOT_START);
		when(slotRepository.findById(SLOT_ID)).thenReturn(Optional.of(othersSlot));
		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(ResourceNotFoundException.class);

		mentor.setStatus(UserAccountStatus.PENDING);
		assertThatThrownBy(() -> service.book(BOOKER_ID, MENTOR_ID, booking(SLOT_ID)))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNothingBooked();
	}

	@Test
	void theMentorTurnsInstantBookingOnAndOff() {
		profile.setInstantBooking(false);
		when(mentorProfileRepository.save(profile)).thenReturn(profile);

		assertThat(service.find(MENTOR_ID).enabled()).isFalse();
		assertThat(service.update(MENTOR_ID, true).enabled()).isTrue();
		assertThat(profile.isInstantBooking()).isTrue();
		assertThat(service.update(MENTOR_ID, false).enabled()).isFalse();
	}

	private InstantBookingService service(NotificationService notifications) {
		return new InstantBookingService(mentorProfileRepository, slotRepository, meetingRepository,
				programRepository, appUserRepository, domainLookupService, menteeProgramService, mentorIntakeService,
				mentorMeetingCapService, mentorCalendar, notifications, mailService, notificationPreferenceService,
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private AppUser teammate(String email, String fullName) {
		AppUser member = user(UUID.randomUUID(), email, fullName, UserRole.MENTEE);
		member.setOrganization(startup);
		return member;
	}

	private void verifyNothingBooked() {
		verify(meetingRepository, never()).saveAndFlush(any(Meeting.class));
		verifyNoInteractions(mentorCalendar, notificationService, mailService);
	}

	private static CreateInstantBookingRequest booking(UUID slotId) {
		return new CreateInstantBookingRequest(slotId, "Yatırım turu hazırlığı",
				" Sunum taslağımıza göz atabilir misiniz? ");
	}

	private static AppUser user(UUID id, String email, String fullName, UserRole role) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setEmail(email);
		user.setFullName(fullName);
		user.setRole(role);
		return user;
	}
}
