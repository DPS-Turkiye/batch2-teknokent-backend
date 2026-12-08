package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
class MentorCalendarGuardTest {

	private static final Instant TEN = Instant.parse("2026-12-10T07:00:00Z");

	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private AppUserRepository appUserRepository;

	private MentorCalendarGuard guard;
	private final AppUser mentor = user();

	@BeforeEach
	void setUp() {
		guard = new MentorCalendarGuard(meetingRepository, appUserRepository);
	}

	// The message says only that the time is taken: a team booking must not learn another team's times.
	@Test
	void refusesATimeThatOverlapsAnotherPlannedMeeting() {
		planned(meeting(TEN, 45, null));

		assertThatThrownBy(() -> guard.requireFree(meeting(TEN.plus(Duration.ofMinutes(30)), 45, null)))
				.isInstanceOf(ConflictException.class)
				.hasMessage("Bu saatte mentorun başka bir planlı görüşmesi var. Lütfen başka bir saat seçin.");
	}

	@Test
	void refusesASecondRequestMeetingAtTheSameStart() {
		planned(meeting(TEN, 45, null));

		assertThatThrownBy(() -> guard.requireFree(meeting(TEN, 30, null))).isInstanceOf(ConflictException.class);
	}

	@Test
	void refusesAMeetingThatRunsIntoTheNextOne() {
		planned(meeting(TEN, 45, null));

		assertThatThrownBy(() -> guard.requireFree(meeting(TEN.minus(Duration.ofMinutes(30)), 45, null)))
				.isInstanceOf(ConflictException.class);
	}

	@Test
	void letsAMeetingStartWhenTheOneBeforeEnds() {
		planned(meeting(TEN, 45, null));

		assertThatCode(() -> guard.requireFree(meeting(TEN.plus(Duration.ofMinutes(45)), 45, null)))
				.doesNotThrowAnyException();
		assertThatCode(() -> guard.requireFree(meeting(TEN.minus(Duration.ofMinutes(45)), 45, null)))
				.doesNotThrowAnyException();
	}

	@Test
	void letsTheCreatorAddATeamToTheirOwnSession() {
		AppUser creator = user();
		planned(meeting(TEN, 60, creator));

		assertThatCode(() -> guard.requireFree(meeting(TEN, 60, creator))).doesNotThrowAnyException();
	}

	@Test
	void anotherCreatorsSessionAtTheSameStartIsStillABooking() {
		planned(meeting(TEN, 60, user()));

		assertThatThrownBy(() -> guard.requireFree(meeting(TEN, 60, user()))).isInstanceOf(ConflictException.class);
	}

	@Test
	void aMeetingMovingALittleDoesNotClashWithItself() {
		Meeting moving = meeting(TEN, 45, null);
		moving.setId(UUID.randomUUID());
		planned(moving);

		assertThatCode(() -> guard.requireFree(moving, TEN.plus(Duration.ofMinutes(15)), 45))
				.doesNotThrowAnyException();
	}

	// Cancelled and completed meetings are not asked for, so they never hold a time.
	@Test
	void looksOnlyAtPlannedMeetingsAfterLockingTheMentor() {
		guard.requireFree(meeting(TEN, 45, null));

		InOrder order = inOrder(appUserRepository, meetingRepository);
		order.verify(appUserRepository).findByIdForUpdate(mentor.getId());
		order.verify(meetingRepository).findByMentorIdInAndStatusAndScheduledAtBetween(List.of(mentor.getId()),
				MeetingStatus.SCHEDULED, TEN.minus(Duration.ofDays(1)), TEN.plus(Duration.ofMinutes(45)));
	}

	@Test
	void leavesMeetingsWithoutAMentorOrNotPlannedAlone() {
		Meeting teamOnly = meeting(TEN, 45, null);
		teamOnly.setMentor(null);
		Meeting held = meeting(TEN, 45, null);
		held.setStatus(MeetingStatus.COMPLETED);

		guard.requireFree(teamOnly);
		guard.requireFree(held);

		verifyNoInteractions(meetingRepository, appUserRepository);
	}

	@Test
	void refusesAProposedTimeTheMentorHasTakenWithoutLockingAnything() {
		planned(meeting(TEN, 45, null));

		assertThatThrownBy(() -> guard.requireFreeToPropose(mentor, null, TEN.plus(Duration.ofMinutes(10)), 30))
				.isInstanceOf(ConflictException.class);
		verify(appUserRepository, never()).findByIdForUpdate(any());
	}

	@Test
	void locksSeveralMentorsInOneOrderWhateverOrderTheyCameIn() {
		UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID high = UUID.fromString("00000000-0000-0000-0000-000000000002");

		guard.lockMentors(List.of(high, low, high));

		InOrder order = inOrder(appUserRepository);
		order.verify(appUserRepository).findByIdForUpdate(low);
		order.verify(appUserRepository).findByIdForUpdate(high);
		order.verifyNoMoreInteractions();
	}

	@Test
	void oneReadOfTheCalendarAnswersForManyTimes() {
		planned(meeting(TEN, 45, null));

		MentorCalendarGuard.Calendar calendar = guard.calendarOf(mentor.getId(), TEN, TEN.plus(Duration.ofHours(3)));

		assertThat(calendar.isFree(TEN.minus(Duration.ofMinutes(45)), 45)).isTrue();
		assertThat(calendar.isFree(TEN.plus(Duration.ofMinutes(15)), 60)).isFalse();
		assertThat(calendar.isFree(TEN.plus(Duration.ofMinutes(45)), 60)).isTrue();
	}

	@Test
	void isFreeOnlyLooks() {
		planned(meeting(TEN, 45, null));

		assertThat(guard.isFree(mentor.getId(), TEN.plus(Duration.ofMinutes(30)), 45)).isFalse();
		assertThat(guard.isFree(mentor.getId(), TEN.plus(Duration.ofMinutes(45)), 45)).isTrue();
		verify(appUserRepository, never()).findByIdForUpdate(any());
	}

	private void planned(Meeting... meetings) {
		when(meetingRepository.findByMentorIdInAndStatusAndScheduledAtBetween(eq(List.of(mentor.getId())),
				eq(MeetingStatus.SCHEDULED), any(), any())).thenReturn(List.of(meetings));
	}

	private Meeting meeting(Instant start, int minutes, AppUser creator) {
		Meeting meeting = new Meeting();
		meeting.setMentor(mentor);
		meeting.setCreatedBy(creator);
		meeting.setScheduledAt(start);
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meeting;
	}

	private static AppUser user() {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setRole(UserRole.MENTOR);
		return user;
	}
}
