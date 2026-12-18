package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MeetingCapPeriod;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.requests.UpdateMentorMeetingCapRequest;
import com.dps.teknokent.dto.responses.MeetingsFullResponse;
import com.dps.teknokent.dto.responses.MentorMeetingCapResponse;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

@ExtendWith(MockitoExtension.class)
class MentorMeetingCapServiceTest {

	/** Wednesday 16 December 2026, 10:00 in Turkey: the week runs from Monday the 14th to Sunday the 20th. */
	private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-16T07:00:00Z"), ZoneOffset.UTC);
	private static final UUID MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID OTHER_MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c2");

	@Mock
	private MentorProfileRepository mentorProfileRepository;
	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private MentorAvailabilitySlotRepository slotRepository;
	@Mock
	private MentorCalendarGuard mentorCalendar;

	private MentorMeetingCapService service;

	@BeforeEach
	void setUp() {
		service = new MentorMeetingCapService(mentorProfileRepository, meetingRepository, slotRepository,
				mentorCalendar, NOW);
	}

	@Test
	void aMentorWithoutACapIsNeverFull() {
		caps(profile(MENTOR_ID, null, null));

		assertThat(service.fullNow(List.of(MENTOR_ID))).isEmpty();
		assertThatCode(() -> service.requireRoom(MENTOR_ID, List.of(turkey(2026, 12, 17, 10))))
				.doesNotThrowAnyException();
		List<Instant> slots = List.of(turkey(2026, 12, 17, 10));
		assertThat(service.withRoom(MENTOR_ID, slots, slot -> slot)).isSameAs(slots);
		verifyNoInteractions(meetingRepository);
	}

	@Test
	void aWeekIsFullWithAsManyMeetingsAsTheCapCountedInTurkeyTimeFromMonday() {
		caps(profile(MENTOR_ID, 2, MeetingCapPeriod.WEEK));
		// 00:30 on Monday the 21st in Turkey is still Sunday in UTC, and belongs to next week.
		starts(MENTOR_ID, turkey(2026, 12, 14, 9), Instant.parse("2026-12-20T21:30:00Z"));
		assertThat(service.fullNow(List.of(MENTOR_ID))).isEmpty();
		verify(meetingRepository).findMentorStarts(anyCollection(), eq(turkey(2026, 12, 14, 0)),
				eq(turkey(2026, 12, 21, 0)));

		starts(MENTOR_ID, turkey(2026, 12, 14, 9), turkey(2026, 12, 20, 23));
		assertThat(service.fullNow(List.of(MENTOR_ID))).containsExactly(Map.entry(MENTOR_ID, MeetingCapPeriod.WEEK));
	}

	@Test
	void aMonthIsFullWithAsManyMeetingsAsTheCapThatMonth() {
		caps(profile(MENTOR_ID, 3, MeetingCapPeriod.MONTH), profile(OTHER_MENTOR_ID, 3, MeetingCapPeriod.MONTH));
		starts(MENTOR_ID, turkey(2026, 12, 1, 9), turkey(2026, 12, 9, 9), turkey(2026, 12, 30, 9));

		assertThat(service.fullNow(List.of(MENTOR_ID, OTHER_MENTOR_ID)))
				.containsExactly(Map.entry(MENTOR_ID, MeetingCapPeriod.MONTH));
		verify(meetingRepository).findMentorStarts(anyCollection(), eq(turkey(2026, 12, 1, 0)),
				eq(turkey(2027, 1, 1, 0)));
	}

	@Test
	void aTimeInAFullWeekIsRefusedWithItsOwnCodeAndOneInTheNextWeekIsNot() {
		caps(profile(MENTOR_ID, 1, MeetingCapPeriod.WEEK));
		starts(MENTOR_ID, turkey(2026, 12, 15, 14));

		assertThatThrownBy(() -> service.requireRoom(MENTOR_ID, List.of(turkey(2026, 12, 18, 10))))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("MENTOR_MEETING_CAP"))
				.hasMessageContaining("görüşme sınırı");
		assertThatCode(() -> service.requireRoom(MENTOR_ID, List.of(turkey(2026, 12, 22, 10))))
				.doesNotThrowAnyException();
	}

	@Test
	void severalTimesAreRefusedWhenAnyOfThemFallsInAFullWeek() {
		caps(profile(MENTOR_ID, 1, MeetingCapPeriod.WEEK));
		starts(MENTOR_ID, turkey(2026, 12, 15, 14));

		assertThatThrownBy(() -> service.requireRoom(MENTOR_ID,
				List.of(turkey(2026, 12, 22, 10), turkey(2026, 12, 18, 10))))
				.isInstanceOf(ConflictException.class);
		verify(meetingRepository).findMentorStarts(anyCollection(), eq(turkey(2026, 12, 14, 0)),
				eq(turkey(2026, 12, 28, 0)));
	}

	@Test
	void theSlotsOfAFullWeekAreNotOffered() {
		caps(profile(MENTOR_ID, 1, MeetingCapPeriod.WEEK));
		starts(MENTOR_ID, turkey(2026, 12, 15, 14));
		Instant thisWeek = turkey(2026, 12, 18, 10);
		Instant nextWeek = turkey(2026, 12, 22, 10);

		assertThat(service.withRoom(MENTOR_ID, List.of(thisWeek, nextWeek), slot -> slot)).containsExactly(nextWeek);
	}

	@Test
	void aStartupIsToldTheDayOfTheFirstFreeSlotInAWeekWithRoom() {
		caps(profile(MENTOR_ID, 1, MeetingCapPeriod.WEEK));
		starts(MENTOR_ID, turkey(2026, 12, 15, 14));
		MentorAvailabilitySlot inFullWeek = slot(turkey(2026, 12, 18, 10));
		MentorAvailabilitySlot taken = slot(turkey(2026, 12, 22, 10));
		MentorAvailabilitySlot free = slot(turkey(2026, 12, 23, 10));
		// Twelve weeks on from this one.
		when(slotRepository.findByMentorIdAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(MENTOR_ID,
				NOW.instant().plus(MeetingSlotTimes.MIN_BOOKING_LEAD), turkey(2027, 3, 8, 0)))
				.thenReturn(List.of(inFullWeek, taken, free));
		when(mentorCalendar.calendarOf(eq(MENTOR_ID), eq(inFullWeek.getStartsAt()), any()))
				.thenReturn(new MentorCalendarGuard.Calendar(List.of(planned(taken.getStartsAt()))));

		assertThat(service.fullNowForStartups(List.of(MENTOR_ID))).containsExactly(Map.entry(MENTOR_ID,
				new MeetingsFullResponse(MeetingCapPeriod.WEEK, LocalDate.of(2026, 12, 23))));
	}

	@Test
	void withoutAnOpenSlotAStartupIsToldTheFirstDayOfTheNextPeriodWithRoom() {
		caps(profile(MENTOR_ID, 1, MeetingCapPeriod.MONTH));
		starts(MENTOR_ID, turkey(2026, 12, 2, 14), turkey(2027, 1, 5, 14));
		when(slotRepository.findByMentorIdAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(
				eq(MENTOR_ID), any(), any())).thenReturn(List.of());

		assertThat(service.fullNowForStartups(List.of(MENTOR_ID))).containsExactly(Map.entry(MENTOR_ID,
				new MeetingsFullResponse(MeetingCapPeriod.MONTH, LocalDate.of(2027, 2, 1))));
	}

	@Test
	void aStartupReadsNothingForAMentorWithRoom() {
		caps(profile(MENTOR_ID, 2, MeetingCapPeriod.WEEK));
		starts(MENTOR_ID, turkey(2026, 12, 15, 14));

		assertThat(service.fullNowForStartups(List.of(MENTOR_ID))).isEmpty();
		verifyNoInteractions(slotRepository, mentorCalendar);
	}

	@Test
	void theMentorSetsTheirCapAndSeesHowManyMeetingsThisWeekHolds() {
		MentorProfile profile = profile(MENTOR_ID, null, null);
		when(mentorProfileRepository.findOneById(MENTOR_ID)).thenReturn(Optional.of(profile));
		when(mentorProfileRepository.save(profile)).thenReturn(profile);
		starts(MENTOR_ID, turkey(2026, 12, 15, 14));

		assertThat(service.update(MENTOR_ID, new UpdateMentorMeetingCapRequest(2, MeetingCapPeriod.WEEK)))
				.isEqualTo(new MentorMeetingCapResponse(2, MeetingCapPeriod.WEEK, 1));
		assertThat(profile.getMeetingCap()).isEqualTo(2);
		assertThat(service.update(MENTOR_ID, new UpdateMentorMeetingCapRequest(null, null)))
				.isEqualTo(new MentorMeetingCapResponse(null, null, 0));
		assertThat(profile.getMeetingCapPeriod()).isNull();
		assertThat(service.find(MENTOR_ID)).isEqualTo(new MentorMeetingCapResponse(null, null, 0));
	}

	private void caps(MentorProfile... profiles) {
		when(mentorProfileRepository.findAllById(any())).thenReturn(Arrays.asList(profiles));
	}

	private void starts(UUID mentorId, Instant... times) {
		when(meetingRepository.findMentorStarts(anyCollection(), any(), any()))
				.thenReturn(Arrays.stream(times).<MeetingRepository.MentorStart>map(time -> new Start(mentorId, time))
						.toList());
	}

	private static MentorProfile profile(UUID id, Integer limit, MeetingCapPeriod period) {
		MentorProfile profile = new MentorProfile();
		profile.setId(id);
		profile.setMeetingCap(limit);
		profile.setMeetingCapPeriod(period);
		return profile;
	}

	private static MentorAvailabilitySlot slot(Instant startsAt) {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setStartsAt(startsAt);
		slot.setDurationMinutes(45);
		return slot;
	}

	private static Meeting planned(Instant at) {
		Meeting meeting = new Meeting();
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meeting;
	}

	private static Instant turkey(int year, int month, int day, int hour) {
		return LocalDateTime.of(year, month, day, hour, 0).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	}

	private record Start(UUID getMentorId, Instant getScheduledAt) implements MeetingRepository.MentorStart {
	}
}
