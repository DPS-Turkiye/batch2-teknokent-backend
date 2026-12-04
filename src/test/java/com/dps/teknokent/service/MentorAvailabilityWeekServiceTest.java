package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MentorAvailabilityWeekResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityException;
import com.dps.teknokent.entity.MentorAvailabilityWeek;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorAvailabilityExceptionRepository;
import com.dps.teknokent.repository.MentorAvailabilityWeekRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;

@ExtendWith(MockitoExtension.class)
class MentorAvailabilityWeekServiceTest {

	/** Monday 7 December 2026; Istanbul is UTC+3. */
	private static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);
	private static final LocalDate SUNDAY = LocalDate.of(2026, 12, 13);
	private static final Instant TEN = Instant.parse("2026-12-07T07:00:00Z");
	private static final Instant NOON = Instant.parse("2026-12-07T09:00:00Z");
	private static final String FIRST = "mail.availabilityWeek.first";
	private static final String SECOND = "mail.availabilityWeek.second";
	private static final String LINK = "/mentor-profile?availability=edit";

	@Mock
	private MentorAvailabilityWeekRepository weekRepository;
	@Mock
	private MentorAvailabilityExceptionRepository exceptionRepository;
	@Mock
	private ProgramMentorRepository programMentorRepository;
	@Mock
	private AppUserRepository appUserRepository;
	@Mock
	private NotificationMailer mailer;
	@Mock
	private PlatformTransactionManager transactionManager;

	private final AppUser mentor = user("Ali Varol", UserRole.MENTOR);

	private MentorAvailabilityWeekService serviceAt(Instant now) {
		return new MentorAvailabilityWeekService(weekRepository, exceptionRepository, programMentorRepository,
				appUserRepository, mailer, transactionManager, Clock.fixed(now, ZoneOffset.UTC));
	}

	@Test
	void mailsMentorsOfRunningStartupProgramsOnMondayAtTenWithTheWeeksDates() {
		inRunningProgram(mentor);
		when(weekRepository.markFirstMailed(mentor.getId(), MONDAY, TEN)).thenReturn(1);

		serviceAt(TEN).sendDueMails();

		verify(mailer).sendWithButton(mentor, NotificationCategory.MEETING_REMINDER, FIRST, LINK, "7 Aralık 2026",
				"13 Aralık 2026");
		MentorAvailabilityWeek made = madeWeek();
		assertThat(made.getMentorId()).isEqualTo(mentor.getId());
		assertThat(made.getWeekStart()).isEqualTo(MONDAY);
		verify(weekRepository, never()).markSecondMailed(any(), any(), any(), any());
	}

	@Test
	void writesTheDatesInTheMentorsLanguage() {
		mentor.setPreferredLanguage(AppLanguage.EN);
		inRunningProgram(mentor);
		when(weekRepository.markFirstMailed(mentor.getId(), MONDAY, TEN)).thenReturn(1);

		serviceAt(TEN).sendDueMails();

		verify(mailer).sendWithButton(mentor, NotificationCategory.MEETING_REMINDER, FIRST, LINK, "7 December 2026",
				"13 December 2026");
	}

	@Test
	void sendsNothingBeforeTenOnMondayNorOnAnyOtherDay() {
		serviceAt(Instant.parse("2026-12-07T06:59:00Z")).sendDueMails();
		serviceAt(Instant.parse("2026-12-08T07:00:00Z")).sendDueMails();
		// 00:30 on Monday in Istanbul is still Sunday in UTC; it is too early either way.
		serviceAt(Instant.parse("2026-12-06T21:30:00Z")).sendDueMails();

		verifyNoInteractions(programMentorRepository, mailer);
	}

	@Test
	void sendsNoMailWhenTheFirstMarkDoesNotTakeBeforeNoon() {
		inRunningProgram(mentor);
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(true);

		serviceAt(TEN.plusSeconds(300)).sendDueMails();

		verifyNoInteractions(mailer);
		verify(weekRepository, never()).saveAndFlush(any());
		verify(weekRepository, never()).markSecondMailed(any(), any(), any(), any());
	}

	@Test
	void sendsTheSecondMailFromNoonToAFirstMailSentTwoHoursBefore() {
		inRunningProgram(mentor);
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(true);
		when(weekRepository.markSecondMailed(mentor.getId(), MONDAY, NOON, TEN)).thenReturn(1);

		serviceAt(NOON).sendDueMails();

		verify(mailer).sendWithButton(mentor, NotificationCategory.MEETING_REMINDER, SECOND, LINK, "7 Aralık 2026",
				"13 Aralık 2026");
	}

	@Test
	void sendsNoMailFromNoonWhenNeitherMarkTakes() {
		inRunningProgram(mentor);
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(true);

		serviceAt(NOON.plusSeconds(3600)).sendDueMails();

		verify(weekRepository).markSecondMailed(mentor.getId(), MONDAY, NOON.plusSeconds(3600),
				NOON.plusSeconds(3600).minus(Duration.ofHours(2)));
		verifyNoInteractions(mailer);
	}

	@Test
	void sendsTheFirstMailLateOnMondayAfterARestartWithoutTheSecondRightAfter() {
		inRunningProgram(mentor);
		Instant late = Instant.parse("2026-12-07T10:00:00Z");
		when(weekRepository.markFirstMailed(mentor.getId(), MONDAY, late)).thenReturn(1);

		serviceAt(late).sendDueMails();

		verify(mailer).sendWithButton(eq(mentor), eq(NotificationCategory.MEETING_REMINDER), eq(FIRST), anyString(),
				any(), any());
		verify(weekRepository, never()).markSecondMailed(any(), any(), any(), any());
	}

	@Test
	void skipsAMentorWhoseDaysOffCoverTheWholeWeek() {
		inRunningProgram(mentor);
		when(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(
				List.of(mentor.getId()), SUNDAY, MONDAY))
				.thenReturn(List.of(daysOff(mentor, MONDAY.minusDays(3), MONDAY.plusDays(2)),
						daysOff(mentor, MONDAY.plusDays(3), SUNDAY.plusDays(10))));

		serviceAt(TEN).sendDueMails();

		verifyNoInteractions(mailer, weekRepository);
	}

	@Test
	void stillMailsAMentorWhoIsOffOnlyPartOfTheWeek() {
		inRunningProgram(mentor);
		when(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(
				List.of(mentor.getId()), SUNDAY, MONDAY))
				.thenReturn(List.of(daysOff(mentor, MONDAY, MONDAY.plusDays(4))));
		when(weekRepository.markFirstMailed(mentor.getId(), MONDAY, TEN)).thenReturn(1);

		serviceAt(TEN).sendDueMails();

		verify(mailer).sendWithButton(eq(mentor), any(), eq(FIRST), anyString(), any(), any());
	}

	@Test
	void skipsAccountsThatAreNotApprovedMentors() {
		AppUser pending = user("Bekleyen Mentor", UserRole.MENTOR);
		pending.setStatus(UserAccountStatus.PENDING);
		AppUser mentee = user("Bir Girişimci", UserRole.MENTEE);
		List<UUID> ids = List.of(pending.getId(), mentee.getId());
		runningProgramMentors(ids);
		when(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(ids, SUNDAY,
				MONDAY)).thenReturn(List.of());
		when(appUserRepository.findAllById(ids)).thenReturn(List.of(pending, mentee));

		serviceAt(TEN).sendDueMails();

		verifyNoInteractions(mailer);
	}

	@Test
	void sendsNothingWhenNoProgramIsRunning() {
		runningProgramMentors(List.of());

		serviceAt(TEN).sendDueMails();

		verifyNoInteractions(mailer, appUserRepository);
	}

	@Test
	void oneMentorFailingDoesNotStopTheOthers() {
		AppUser other = user("Önder Altan", UserRole.MENTOR);
		List<UUID> ids = List.of(mentor.getId(), other.getId());
		runningProgramMentors(ids);
		when(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(ids, SUNDAY,
				MONDAY)).thenReturn(List.of());
		when(appUserRepository.findAllById(ids)).thenReturn(List.of(mentor, other));
		when(appUserRepository.findById(other.getId())).thenReturn(Optional.of(other));
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.thenThrow(new IllegalStateException("database hiccup"));
		// Stubbed for both, so the outcome does not depend on which of the two random ids is sorted first.
		when(weekRepository.existsByMentorIdAndWeekStart(other.getId(), MONDAY)).thenReturn(false);
		when(weekRepository.markFirstMailed(other.getId(), MONDAY, TEN)).thenReturn(1);

		serviceAt(TEN).sendDueMails();

		verify(mailer).sendWithButton(eq(other), any(), eq(FIRST), anyString(), any(), any());
		verify(mailer, never()).sendWithButton(eq(mentor), any(), anyString(), anyString(), any(), any());
	}

	@Test
	void marksTheRowMadeAtTheSameMomentElsewhere() {
		inRunningProgram(mentor);
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(false, true);
		when(weekRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));
		when(weekRepository.markFirstMailed(mentor.getId(), MONDAY, TEN)).thenReturn(1);

		serviceAt(TEN).sendDueMails();

		verify(weekRepository).saveAndFlush(any());
		verify(weekRepository).markFirstMailed(mentor.getId(), MONDAY, TEN);
		verify(mailer).sendWithButton(eq(mentor), any(), eq(FIRST), anyString(), any(), any());
	}

	@Test
	void aMailThatFailsDoesNotStopTheJob() {
		inRunningProgram(mentor);
		when(weekRepository.markFirstMailed(mentor.getId(), MONDAY, TEN)).thenReturn(1);
		doThrow(new IllegalStateException("broken")).when(mailer)
				.sendWithButton(any(), any(), anyString(), anyString(), any(), any());

		serviceAt(TEN).sendDueMails();

		verify(mailer).sendWithButton(any(), any(), anyString(), anyString(), any(), any());
	}

	@Test
	void asksAMentorOfARunningProgramWhoHasNotUpdatedThisWeek() {
		knownMentor();
		mentorInRunningProgram(MONDAY, true);
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(Optional.empty());

		MentorAvailabilityWeekResponse week = serviceAt(Instant.parse("2026-12-09T12:00:00Z")).current(mentor.getId());

		assertThat(week).isEqualTo(new MentorAvailabilityWeekResponse(MONDAY, SUNDAY, null, null, true));
	}

	@Test
	void doesNotAskAMentorWhoUpdatedThisWeek() {
		knownMentor();
		Instant earlier = Instant.parse("2026-12-08T08:00:00Z");
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.thenReturn(Optional.of(week(null, earlier, null)));

		assertThat(serviceAt(Instant.parse("2026-12-09T12:00:00Z")).current(mentor.getId()))
				.isEqualTo(new MentorAvailabilityWeekResponse(MONDAY, SUNDAY, earlier, null, false));
	}

	@Test
	void doesNotAskAMentorWhoPutThePromptAwayThisWeek() {
		knownMentor();
		Instant earlier = Instant.parse("2026-12-08T08:00:00Z");
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.thenReturn(Optional.of(week(TEN, null, earlier)));

		assertThat(serviceAt(Instant.parse("2026-12-09T12:00:00Z")).current(mentor.getId()))
				.isEqualTo(new MentorAvailabilityWeekResponse(MONDAY, SUNDAY, null, earlier, false));
	}

	@Test
	void doesNotAskAMentorOutsideRunningPrograms() {
		knownMentor();
		mentorInRunningProgram(MONDAY, false);
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(Optional.empty());

		assertThat(serviceAt(Instant.parse("2026-12-09T12:00:00Z")).current(mentor.getId()).promptDue()).isFalse();
	}

	@Test
	void doesNotAskAMentorOffTheWholeWeek() {
		knownMentor();
		mentorInRunningProgram(MONDAY, true);
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(Optional.empty());
		when(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(
				List.of(mentor.getId()), SUNDAY, MONDAY))
				.thenReturn(List.of(daysOff(mentor, MONDAY, SUNDAY)));

		assertThat(serviceAt(Instant.parse("2026-12-09T12:00:00Z")).current(mentor.getId()).promptDue()).isFalse();
	}

	@Test
	void sundayNightInIstanbulStillBelongsToThatWeek() {
		knownMentor();
		LocalDate previousMonday = MONDAY.minusWeeks(1);
		mentorInRunningProgram(previousMonday, true);
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), previousMonday)).thenReturn(Optional.empty());

		// 23:30 on Sunday 6 December in Istanbul.
		MentorAvailabilityWeekResponse week = serviceAt(Instant.parse("2026-12-06T20:30:00Z")).current(mentor.getId());

		assertThat(week.weekStart()).isEqualTo(previousMonday);
		assertThat(week.weekEnd()).isEqualTo(MONDAY.minusDays(1));
	}

	@Test
	void confirmingCountsAsThisWeeksUpdateAndAnswersWithTheRowAsStored() {
		knownMentor();
		Instant now = Instant.parse("2026-12-08T08:00:00Z");
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.thenReturn(Optional.of(week(null, now, null)));

		MentorAvailabilityWeekResponse week = serviceAt(now).confirm(mentor.getId());

		verify(weekRepository).markConfirmed(mentor.getId(), MONDAY, now);
		assertThat(madeWeek().getWeekStart()).isEqualTo(MONDAY);
		assertThat(week).isEqualTo(new MentorAvailabilityWeekResponse(MONDAY, SUNDAY, now, null, false));
	}

	@Test
	void dismissingPutsThePromptAwayAndAnswersWithTheRowAsStored() {
		knownMentor();
		Instant first = Instant.parse("2026-12-08T08:00:00Z");
		Instant now = Instant.parse("2026-12-09T08:00:00Z");
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(true);
		when(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.thenReturn(Optional.of(week(TEN, null, first)));

		MentorAvailabilityWeekResponse response = serviceAt(now).dismiss(mentor.getId());

		verify(weekRepository).markDismissed(mentor.getId(), MONDAY, now);
		verify(weekRepository, never()).markConfirmed(any(), any(), any());
		assertThat(response).isEqualTo(new MentorAvailabilityWeekResponse(MONDAY, SUNDAY, null, first, false));
	}

	@Test
	void aChangeToTheTimesMarksTheWeekAsUpdated() {
		Instant now = Instant.parse("2026-12-10T15:00:00Z");
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY)).thenReturn(true);

		serviceAt(now).markChanged(mentor.getId());

		verify(weekRepository).markConfirmed(mentor.getId(), MONDAY, now);
	}

	@Test
	void aChangeIsRecordedOnlyOnceTheChangeCommits() {
		Instant now = Instant.parse("2026-12-10T15:00:00Z");
		TransactionSynchronizationManager.initSynchronization();
		try {
			serviceAt(now).markChanged(mentor.getId());
			verifyNoInteractions(weekRepository);

			TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
		} finally {
			TransactionSynchronizationManager.clearSynchronization();
		}

		verify(weekRepository).markConfirmed(mentor.getId(), MONDAY, now);
	}

	@Test
	void aChangeThatCannotBeRecordedStillGoesThrough() {
		when(weekRepository.existsByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.thenThrow(new IllegalStateException("database hiccup"));
		MentorAvailabilityWeekService service = serviceAt(TEN);
		UUID mentorId = mentor.getId();

		assertThatCode(() -> service.markChanged(mentorId)).doesNotThrowAnyException();
	}

	@Test
	void refusesAnAccountThatIsNotAMentor() {
		AppUser mentee = user("Bir Girişimci", UserRole.MENTEE);
		when(appUserRepository.findById(mentee.getId())).thenReturn(Optional.of(mentee));
		MentorAvailabilityWeekService service = serviceAt(TEN);
		UUID menteeId = mentee.getId();
		UUID unknown = UUID.randomUUID();

		assertThatThrownBy(() -> service.confirm(menteeId)).isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.dismiss(menteeId)).isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.current(unknown)).isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(weekRepository);
	}

	@Test
	void findsTheMondayOfAnyDay() {
		assertThat(MentorAvailabilityWeekService.weekStartOf(MONDAY)).isEqualTo(MONDAY);
		assertThat(MentorAvailabilityWeekService.weekStartOf(SUNDAY)).isEqualTo(MONDAY);
		assertThat(MentorAvailabilityWeekService.weekStartOf(MONDAY.plusDays(3))).isEqualTo(MONDAY);
	}

	private void runningProgramMentors(List<UUID> ids) {
		when(programMentorRepository.findMentorIdsInProgramsRunning(ProgramMentorStatus.ACCEPTED, ProgramStatus.ACTIVE,
				ProgramType.STARTUP_MENTORING, MONDAY, SUNDAY)).thenReturn(ids);
	}

	private void inRunningProgram(AppUser user) {
		List<UUID> ids = List.of(user.getId());
		runningProgramMentors(ids);
		lenient().when(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(ids,
				SUNDAY, MONDAY)).thenReturn(List.of());
		when(appUserRepository.findAllById(ids)).thenReturn(List.of(user));
		lenient().when(appUserRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}

	private void knownMentor() {
		when(appUserRepository.findById(mentor.getId())).thenReturn(Optional.of(mentor));
	}

	private void mentorInRunningProgram(LocalDate weekStart, boolean running) {
		when(programMentorRepository.isMentorInProgramRunning(mentor.getId(), ProgramMentorStatus.ACCEPTED,
				ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, weekStart, weekStart.plusDays(6)))
				.thenReturn(running);
	}

	private MentorAvailabilityWeek madeWeek() {
		ArgumentCaptor<MentorAvailabilityWeek> made = ArgumentCaptor.forClass(MentorAvailabilityWeek.class);
		verify(weekRepository).saveAndFlush(made.capture());
		return made.getValue();
	}

	private MentorAvailabilityWeek week(@Nullable Instant firstMailedAt, @Nullable Instant confirmedAt,
			@Nullable Instant dismissedAt) {
		MentorAvailabilityWeek week = MentorAvailabilityWeek.create(mentor.getId(), MONDAY);
		week.setFirstMailedAt(firstMailedAt);
		week.setConfirmedAt(confirmedAt);
		week.setDismissedAt(dismissedAt);
		return week;
	}

	private static MentorAvailabilityException daysOff(AppUser mentor, LocalDate from, LocalDate to) {
		MentorAvailabilityException off = new MentorAvailabilityException();
		off.setMentor(mentor);
		off.setStartsOn(from);
		off.setEndsOn(to);
		return off;
	}

	private static AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@tekno.test");
		user.setRole(role);
		return user;
	}
}
