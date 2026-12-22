package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MeetingCadence;
import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.CoordinatorMeetingListResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.service.CoordinatorProgramService.Snapshot;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.MeetingsExport;

@ExtendWith(MockitoExtension.class)
class CoordinatorMeetingServiceTest {

	@Mock
	private CoordinatorProgramService programService;
	@Mock
	private MeetingFeedbackRepository meetingFeedbackRepository;
	@InjectMocks
	private CoordinatorMeetingService service;

	private static final UUID COORDINATOR_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final LocalDate TODAY = LocalDate.of(2026, 9, 16);
	private static final Instant NOW = at(TODAY, 10, 0);

	private final AppUser coordinator = user("Elif Demir", UserRole.COORDINATOR);
	private final AppUser ahmet = user("Ahmet Can", UserRole.MENTOR);
	private final AppUser ayse = user("Ayşe Demir", UserRole.MENTOR);
	private final AppUser founder = user("Zeynep Kaya", UserRole.MENTEE);
	private final Organization nova = organization("Nova Robotics");
	private final Organization vega = organization("Vega");
	private final Program stars = program("METU Stars 2026");
	private final Program build = program("Build 2026");

	@Test
	void eachMeetingHasOneStatusAndAMissedOneIsNeverHeld() {
		Meeting upcoming = meeting(ahmet, nova, at(TODAY, 11, 0));
		Meeting running = meeting(ahmet, nova, at(TODAY, 9, 30));
		Meeting completed = meeting(ahmet, nova, at(TODAY.minusDays(1), 10, 0));
		completed.setStatus(MeetingStatus.COMPLETED);
		Meeting confirmed = meeting(ahmet, nova, at(TODAY.minusDays(2), 10, 0));
		confirmed.setHeldConfirmedAt(at(TODAY.minusDays(2), 11, 0));
		Meeting unconfirmed = meeting(ahmet, nova, at(TODAY.minusDays(3), 10, 0));
		Meeting noShow = meeting(ahmet, nova, at(TODAY.minusDays(4), 10, 0));
		noShow.setNoShowAt(at(TODAY.minusDays(4), 11, 0));
		Meeting cancelled = meeting(ahmet, nova, at(TODAY.plusDays(2), 10, 0));
		cancelled.setStatus(MeetingStatus.CANCELLED);

		assertThat(CoordinatorMeetingService.statusOf(upcoming, NOW)).isEqualTo(MeetingListStatus.PLANNED);
		assertThat(CoordinatorMeetingService.statusOf(running, NOW)).isEqualTo(MeetingListStatus.PLANNED);
		assertThat(CoordinatorMeetingService.statusOf(completed, NOW)).isEqualTo(MeetingListStatus.HELD);
		assertThat(CoordinatorMeetingService.statusOf(confirmed, NOW)).isEqualTo(MeetingListStatus.HELD);
		assertThat(CoordinatorMeetingService.statusOf(unconfirmed, NOW)).isEqualTo(MeetingListStatus.UNCONFIRMED);
		assertThat(CoordinatorMeetingService.statusOf(noShow, NOW)).isEqualTo(MeetingListStatus.NO_SHOW);
		assertThat(CoordinatorMeetingService.statusOf(cancelled, NOW)).isEqualTo(MeetingListStatus.CANCELLED);
	}

	@Test
	void withoutARangeItListsTheLastAndNextThirtyDaysNewestFirstCancelledIncluded() {
		Meeting tooOld = meeting(ahmet, nova, at(TODAY.minusDays(31), 10, 0));
		Meeting oldest = meeting(ahmet, nova, at(TODAY.minusDays(30), 0, 0));
		Meeting cancelled = meeting(ayse, vega, at(TODAY.plusDays(3), 10, 0));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		Meeting latest = meeting(ahmet, vega, at(TODAY.plusDays(30), 23, 0));
		Meeting tooLate = meeting(ahmet, vega, at(TODAY.plusDays(31), 0, 0));
		stubScope(List.of(stars), Map.of(), tooOld, oldest, cancelled, latest, tooLate);

		var list = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 25);

		assertThat(list.from()).isEqualTo(TODAY.minusDays(30));
		assertThat(list.to()).isEqualTo(TODAY.plusDays(30));
		assertThat(list.meetings().content()).extracting(CoordinatorMeetingListResponse.Row::id)
				.containsExactly(latest.getId(), cancelled.getId(), oldest.getId());
		assertThat(list.meetings().content().get(1).status()).isEqualTo(MeetingListStatus.CANCELLED);
		assertThat(list.meetings().totalElements()).isEqualTo(3);
	}

	@Test
	void theMentorAndStatusFiltersNarrowTheRowsWhileTheirOptionsCoverTheWholeRange() {
		Meeting ahmetHeld = meeting(ahmet, nova, at(TODAY.minusDays(2), 10, 0));
		ahmetHeld.setStatus(MeetingStatus.COMPLETED);
		Meeting ahmetPlanned = meeting(ahmet, vega, at(TODAY.plusDays(2), 10, 0));
		Meeting ayseHeld = meeting(ayse, vega, at(TODAY.minusDays(1), 10, 0));
		ayseHeld.setStatus(MeetingStatus.COMPLETED);
		stubScope(List.of(stars), Map.of(), ahmetHeld, ahmetPlanned, ayseHeld);

		var list = service.list(COORDINATOR_ID, null, null, null, ahmet.getId(), MeetingListStatus.HELD, 0, 25);

		assertThat(list.meetings().content()).singleElement()
				.satisfies(row -> assertThat(row.id()).isEqualTo(ahmetHeld.getId()));
		assertThat(list.mentors()).extracting(CoordinatorMeetingListResponse.Option::name)
				.containsExactly("Ahmet Can", "Ayşe Demir");
		assertThat(list.statusCounts()).containsExactly(
				new CoordinatorMeetingListResponse.StatusCount(MeetingListStatus.PLANNED, 1),
				new CoordinatorMeetingListResponse.StatusCount(MeetingListStatus.HELD, 1));
		assertThat(list.programs()).containsExactly(
				new CoordinatorMeetingListResponse.Option(stars.getId(), "METU Stars 2026"));
	}

	@Test
	void pagesCountEveryMatchingMeeting() {
		Meeting first = meeting(ahmet, nova, at(TODAY.plusDays(3), 10, 0));
		Meeting second = meeting(ahmet, nova, at(TODAY.plusDays(2), 10, 0));
		Meeting third = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		stubScope(List.of(stars), Map.of(), first, second, third);

		var page = service.list(COORDINATOR_ID, null, null, null, null, null, 1, 2);

		assertThat(page.meetings().content()).extracting(CoordinatorMeetingListResponse.Row::id)
				.containsExactly(third.getId());
		assertThat(page.meetings().totalElements()).isEqualTo(3);
		assertThat(page.meetings().totalPages()).isEqualTo(2);
	}

	@Test
	void theExcelHasEveryRowThePagesHaveForTheSameFilters() {
		Meeting[] meetings = new Meeting[CoordinatorMeetingService.MAX_PAGE_SIZE + 5];
		for (int i = 0; i < meetings.length; i++) {
			meetings[i] = meeting(i % 2 == 0 ? ahmet : ayse, nova, at(TODAY.plusDays(i % 28 + 1), 10, 0));
		}
		stubScope(List.of(stars), Map.of(), meetings);

		var all = service.export(COORDINATOR_ID, null, null, null, null, null);
		var firstPage = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 100);
		var secondPage = service.list(COORDINATOR_ID, null, null, null, null, null, 1, 100);
		var ofAhmet = service.export(COORDINATOR_ID, null, null, null, ahmet.getId(), MeetingListStatus.PLANNED);

		assertThat(all.lines()).extracting(MeetingsExport.Line::meeting).hasSize(meetings.length)
				.startsWith(firstPage.meetings().content().toArray(CoordinatorMeetingListResponse.Row[]::new))
				.endsWith(secondPage.meetings().content().toArray(CoordinatorMeetingListResponse.Row[]::new));
		assertThat(ofAhmet.lines()).hasSize(53)
				.allSatisfy(line -> assertThat(line.meeting().mentorName()).isEqualTo("Ahmet Can"));
	}

	@Test
	void theExcelHasTheMentorsExpertiseAndMarksATopicThatIsATypedAgenda() {
		ahmet.setExpertise(List.of("Finansman", "Satış"));
		MentorshipRequest agenda = MentorshipRequest.forCalendarMeeting(ahmet, nova, ahmet, "Ortak meselesi");
		agenda.setProgram(stars);
		Meeting planned = meeting(ahmet, nova, at(TODAY.plusDays(3), 10, 0));
		planned.setMentorshipRequest(agenda);
		Meeting requested = meeting(ahmet, vega, at(TODAY.plusDays(2), 10, 0));
		requested.setMentorshipRequest(request(ahmet, vega, stars, MentorshipRequestFormat.SINGLE_MEETING));
		Meeting withoutMentor = meeting(null, nova, at(TODAY.plusDays(1), 10, 0));
		stubScope(List.of(stars), Map.of(), planned, requested, withoutMentor);

		var lines = service.export(COORDINATOR_ID, null, null, null, null, null).lines();

		assertThat(lines).extracting(MeetingsExport.Line::typedAgenda).containsExactly(true, false, false);
		assertThat(lines).extracting(MeetingsExport.Line::mentorExpertise)
				.containsExactly(List.of("Finansman", "Satış"), List.of("Finansman", "Satış"), List.of());
	}

	@Test
	void theExcelOfAnotherCoordinatorsProgramIsRefused() {
		when(programService.requireCoordinatorOrAdmin(COORDINATOR_ID)).thenReturn(coordinator);
		when(programService.managedPrograms(coordinator)).thenReturn(List.of(stars));
		when(programService.requireManagedProgram(COORDINATOR_ID, build.getId()))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));

		assertThatThrownBy(() -> service.export(COORDINATOR_ID, null, null, build.getId(), null, null))
				.isInstanceOf(InvalidRequestException.class);
		verify(programService, never()).snapshot(any());
	}

	@Test
	void aProgramFilterGoesThroughTheManagedProgramCheck() {
		when(programService.requireCoordinatorOrAdmin(COORDINATOR_ID)).thenReturn(coordinator);
		when(programService.managedPrograms(coordinator)).thenReturn(List.of(stars));
		when(programService.requireManagedProgram(COORDINATOR_ID, build.getId()))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));

		assertThatThrownBy(() -> service.list(COORDINATOR_ID, null, null, build.getId(), null, null, 0, 25))
				.isInstanceOf(InvalidRequestException.class);
		verify(programService, never()).snapshot(any());
	}

	@Test
	void aProgramFilterListsOnlyThatProgramsMeetings() {
		Meeting inStars = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		when(programService.requireCoordinatorOrAdmin(COORDINATOR_ID)).thenReturn(coordinator);
		when(programService.managedPrograms(coordinator)).thenReturn(List.of(stars, build));
		when(programService.requireManagedProgram(COORDINATOR_ID, build.getId())).thenReturn(build);
		when(programService.snapshot(List.of(build))).thenReturn(
				snapshot(List.of(build), Map.of(build.getId(), List.of(vega)), Map.of(), Map.of(), inStars));

		var list = service.list(COORDINATOR_ID, null, null, build.getId(), null, null, 0, 25);

		assertThat(list.meetings().content()).isEmpty();
		assertThat(list.programs()).extracting(CoordinatorMeetingListResponse.Option::name)
				.containsExactly("METU Stars 2026", "Build 2026");
	}

	@Test
	void aMeetingIsListedUnderTheProgramItWasRequestedIn() {
		Meeting inBuild = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		inBuild.setMentorshipRequest(request(ahmet, nova, build, MentorshipRequestFormat.SINGLE_MEETING));
		stubScope(List.of(stars, build), Map.of(build.getId(), List.of(nova)), inBuild);

		var list = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 25);

		assertThat(list.meetings().content()).singleElement()
				.satisfies(row -> assertThat(row.programName()).isEqualTo("Build 2026"));
	}

	@Test
	void aRequestedMeetingShowsTheRequestsTopicModeAndFormat() {
		Meeting requested = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		MentorshipRequest request = request(ahmet, nova, stars, MentorshipRequestFormat.SINGLE_MEETING);
		request.setSupportArea("  Finansal model ");
		request.setMeetingMode(MeetingMode.IN_PERSON);
		requested.setMentorshipRequest(request);
		stubScope(List.of(stars), Map.of(), requested);

		var row = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 25).meetings().content().getFirst();

		assertThat(row.topic()).isEqualTo("Finansal model");
		assertThat(row.mode()).isEqualTo(MeetingMode.IN_PERSON);
		assertThat(row.cadence()).isEqualTo(MeetingCadence.SINGLE);
		assertThat(row.durationMinutes()).isEqualTo(45);
	}

	@Test
	void aMeetingWithoutARequestTakesThePairsLatestTopicButNoGuessedModeOrFormat() {
		Meeting booked = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		MentorshipRequest older = request(ahmet, nova, stars, MentorshipRequestFormat.REGULAR);
		older.setSupportArea("Pazarlama");
		older.setCreatedAt(at(TODAY.minusDays(20), 10, 0));
		MentorshipRequest newer = request(ahmet, nova, stars, MentorshipRequestFormat.REGULAR);
		newer.setSupportArea("Yatırım");
		newer.setCreatedAt(at(TODAY.minusDays(5), 10, 0));
		MentorshipRequest otherMentors = request(ayse, nova, stars, MentorshipRequestFormat.REGULAR);
		otherMentors.setSupportArea("Hukuk");
		otherMentors.setCreatedAt(at(TODAY.minusDays(1), 10, 0));
		when(programService.requireCoordinatorOrAdmin(COORDINATOR_ID)).thenReturn(coordinator);
		when(programService.managedPrograms(coordinator)).thenReturn(List.of(stars));
		when(programService.snapshot(List.of(stars))).thenReturn(snapshot(List.of(stars), Map.of(), Map.of(),
				Map.of(nova.getId(), List.of(older, otherMentors, newer)), booked));

		var row = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 25).meetings().content().getFirst();

		assertThat(row.topic()).isEqualTo("Yatırım");
		assertThat(row.mode()).isNull();
		assertThat(row.cadence()).isNull();
	}

	@Test
	void aMeetingWithoutARequestIsRegularWhenThePairHasAMentorship() {
		Meeting booked = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		Mentorship mentorship = new Mentorship();
		mentorship.setId(UUID.randomUUID());
		mentorship.setMentor(ahmet);
		mentorship.setOrganization(nova);
		Snapshot snapshot = snapshot(List.of(stars), Map.of(), Map.of(nova.getId(), List.of(mentorship)), Map.of(),
				booked);

		assertThat(CoordinatorMeetingService.cadenceOf(booked, snapshot)).isEqualTo(MeetingCadence.REGULAR);
		assertThat(CoordinatorMeetingService.cadenceOf(meeting(ayse, nova, NOW), snapshot)).isNull();
	}

	@Test
	void refusesABackwardsOrTooLongRangeAndABadPage() {
		stubScope(List.of(stars), Map.of());

		assertThatThrownBy(() -> service.list(COORDINATOR_ID, TODAY, TODAY.minusDays(1), null, null, null, 0, 25))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.list(COORDINATOR_ID, TODAY, TODAY.plusDays(366), null, null, null, 0, 25))
				.isInstanceOf(InvalidRequestException.class);
		assertThat(service.list(COORDINATOR_ID, TODAY, TODAY.plusDays(365), null, null, null, 0, 25).to())
				.isEqualTo(TODAY.plusDays(365));
		assertThatThrownBy(() -> service.list(COORDINATOR_ID, null, null, null, null, null, -1, 25))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.list(COORDINATOR_ID, null, null, null, null, null, 0, 101))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void theDetailShowsTheGoalWhoAskedAndBothSidesScoresButNoFreeText() {
		Meeting held = meeting(ahmet, nova, at(TODAY.minusDays(1), 10, 0));
		held.setHeldConfirmedAt(at(TODAY.minusDays(1), 11, 0));
		MentorshipRequest request = request(ahmet, nova, stars, MentorshipRequestFormat.REGULAR);
		request.setExpectedOutcome(" Yatırımcı sunumu hazır olsun ");
		request.setRequester(founder);
		held.setMentorshipRequest(request);
		stubScope(List.of(stars), Map.of(), held);
		when(meetingFeedbackRepository.findByMeetingIdOrderByCreatedAtAsc(held.getId())).thenReturn(List.of(
				feedback(held, ahmet, List.of(5, 4), "Çok verimliydi"),
				feedback(held, founder, List.of(3), "Daha uzun olabilirdi")));

		var detail = service.detail(COORDINATOR_ID, held.getId());

		assertThat(detail.meeting().status()).isEqualTo(MeetingListStatus.HELD);
		assertThat(detail.goal()).isEqualTo("Yatırımcı sunumu hazır olsun");
		assertThat(detail.requesterName()).isEqualTo("Zeynep Kaya");
		assertThat(detail.heldConfirmedAt()).isEqualTo(held.getHeldConfirmedAt());
		assertThat(detail.noShowAt()).isNull();
		assertThat(detail.ratings()).extracting(rating -> rating.side(), rating -> rating.scores())
				.containsExactly(
						tuple(MeetingFeedbackSide.MENTOR, List.of(5, 4)),
						tuple(MeetingFeedbackSide.MENTEE, List.of(3)));
	}

	@Test
	void aCancelledMeetingShowsItsCategoryWhoCancelledAndALateCancelButNeverTheNote() {
		Meeting cancelled = meeting(ahmet, nova, at(TODAY.plusDays(1), 10, 0));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		cancelled.setCancelledAt(at(TODAY, 18, 0));
		cancelled.setCancelledBy(founder);
		cancelled.setCancelCategory(MeetingCancelCategory.ILLNESS);
		cancelled.setCancelNote("Ateşim var");
		cancelled.setCancelledLate(true);
		Meeting planned = meeting(ahmet, nova, at(TODAY.plusDays(2), 10, 0));
		stubScope(List.of(stars), Map.of(), cancelled, planned);

		var rows = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 25).meetings().content();
		var detail = service.detail(COORDINATOR_ID, cancelled.getId());

		assertThat(rows).extracting(CoordinatorMeetingListResponse.Row::id,
				CoordinatorMeetingListResponse.Row::status,
				CoordinatorMeetingListResponse.Row::cancelCategory,
				CoordinatorMeetingListResponse.Row::cancelledByName,
				CoordinatorMeetingListResponse.Row::cancelledLate)
				.containsExactly(
						tuple(planned.getId(), MeetingListStatus.PLANNED, null, null, false),
						tuple(cancelled.getId(), MeetingListStatus.CANCELLED, MeetingCancelCategory.ILLNESS,
								"Zeynep Kaya", true));
		assertThat(detail.cancelledAt()).isEqualTo(cancelled.getCancelledAt());
		assertThat(detail.toString()).doesNotContain("Ateşim var");
	}

	@Test
	void aMeetingOutsideTheCallersProgramsIsNotFound() {
		Meeting elsewhere = meeting(ahmet, nova, at(TODAY, 11, 0));
		stubScope(List.of(stars), Map.of(stars.getId(), List.of(vega)), elsewhere);

		assertThatThrownBy(() -> service.detail(COORDINATOR_ID, elsewhere.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(meetingFeedbackRepository);
	}

	@Test
	void aNoShowOrCancelledMeetingIsNeverHeldEvenIfItWasConfirmed() {
		Meeting noShow = meeting(ahmet, nova, at(TODAY.minusDays(1), 10, 0));
		noShow.setHeldConfirmedAt(at(TODAY.minusDays(1), 11, 0));
		noShow.setNoShowAt(at(TODAY.minusDays(1), 11, 30));
		Meeting cancelled = meeting(ahmet, nova, at(TODAY.minusDays(1), 10, 0));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		cancelled.setHeldConfirmedAt(at(TODAY.minusDays(1), 11, 0));

		assertThat(CoordinatorMeetingService.statusOf(noShow, NOW)).isEqualTo(MeetingListStatus.NO_SHOW);
		assertThat(CoordinatorMeetingService.statusOf(cancelled, NOW)).isEqualTo(MeetingListStatus.CANCELLED);
	}

	@Test
	void aShortTermRequestIsRegularAndAnExpertReferralHasNoCadence() {
		Meeting shortTerm = meeting(ahmet, nova, NOW);
		shortTerm.setMentorshipRequest(request(ahmet, nova, stars, MentorshipRequestFormat.SHORT_TERM));
		Meeting referral = meeting(ahmet, nova, NOW);
		referral.setMentorshipRequest(request(ahmet, nova, stars, MentorshipRequestFormat.EXPERT_REFERRAL));
		Snapshot snapshot = snapshot(List.of(stars), Map.of(), Map.of(), Map.of());

		assertThat(CoordinatorMeetingService.cadenceOf(shortTerm, snapshot)).isEqualTo(MeetingCadence.REGULAR);
		assertThat(CoordinatorMeetingService.cadenceOf(referral, snapshot)).isNull();
	}

	@Test
	void aMeetingWithoutAMentorIsListedWithoutAMentorTopicOrCadence() {
		Meeting unassigned = meeting(null, nova, at(TODAY.plusDays(1), 10, 0));
		stubScope(List.of(stars), Map.of(), unassigned);

		var list = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 25);

		assertThat(list.meetings().content()).singleElement().satisfies(row -> {
			assertThat(row.mentorId()).isNull();
			assertThat(row.mentorName()).isNull();
			assertThat(row.topic()).isNull();
			assertThat(row.cadence()).isNull();
		});
		assertThat(list.mentors()).isEmpty();
	}

	@Test
	void meetingsAtTheSameTimeKeepOneOrderSoNoRowMovesBetweenPages() {
		Instant slot = at(TODAY.plusDays(1), 10, 0);
		Meeting first = meeting(ahmet, nova, slot);
		first.setId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
		Meeting second = meeting(ayse, vega, slot);
		second.setId(UUID.fromString("00000000-0000-0000-0000-000000000002"));
		stubScope(List.of(stars), Map.of(), second, first);

		var firstPage = service.list(COORDINATOR_ID, null, null, null, null, null, 0, 1);
		var secondPage = service.list(COORDINATOR_ID, null, null, null, null, null, 1, 1);

		assertThat(firstPage.meetings().content().getFirst().id()).isEqualTo(first.getId());
		assertThat(secondPage.meetings().content().getFirst().id()).isEqualTo(second.getId());
	}

	@Test
	void aRangeWithOneEndGivenRunsSixtyDaysFromIt() {
		stubScope(List.of(stars), Map.of());

		var fromOnly = service.list(COORDINATOR_ID, LocalDate.of(2027, 2, 1), null, null, null, null, 0, 25);
		var toOnly = service.list(COORDINATOR_ID, null, LocalDate.of(2025, 1, 31), null, null, null, 0, 25);

		assertThat(fromOnly.to()).isEqualTo(LocalDate.of(2027, 4, 2));
		assertThat(toOnly.from()).isEqualTo(LocalDate.of(2024, 12, 2));
	}

	@Test
	void refusesADayOutsideTheSupportedYears() {
		stubScope(List.of(stars), Map.of());
		LocalDate far = LocalDate.of(999_999_999, 12, 31);

		assertThatThrownBy(() -> service.list(COORDINATOR_ID, far, far, null, null, null, 0, 25))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.list(COORDINATOR_ID, LocalDate.of(1999, 12, 31), LocalDate.of(2000, 1, 2),
				null, null, null, 0, 25)).isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void aMeetingBookedWithoutARequestHasNoGoalOrRequesterAndMayHaveNoScores() {
		Meeting booked = meeting(ahmet, nova, at(TODAY.minusDays(1), 10, 0));
		stubScope(List.of(stars), Map.of(), booked);
		when(meetingFeedbackRepository.findByMeetingIdOrderByCreatedAtAsc(booked.getId())).thenReturn(List.of());

		var detail = service.detail(COORDINATOR_ID, booked.getId());

		assertThat(detail.goal()).isNull();
		assertThat(detail.requesterName()).isNull();
		assertThat(detail.ratings()).isEmpty();
		assertThat(detail.meeting().status()).isEqualTo(MeetingListStatus.UNCONFIRMED);
	}

	/** Every program has nova and vega as its teams unless {@code teams} names them. */
	private void stubScope(List<Program> programs, Map<UUID, List<Organization>> teams, Meeting... meetings) {
		when(programService.requireCoordinatorOrAdmin(COORDINATOR_ID)).thenReturn(coordinator);
		when(programService.managedPrograms(coordinator)).thenReturn(programs);
		when(programService.snapshot(programs)).thenReturn(snapshot(programs, teams, Map.of(), Map.of(), meetings));
	}

	private Snapshot snapshot(
			List<Program> programs,
			Map<UUID, List<Organization>> teams,
			Map<UUID, List<Mentorship>> mentorships,
			Map<UUID, List<MentorshipRequest>> acceptedRequests,
			Meeting... meetings) {
		Map<UUID, List<ProgramStartup>> startups = programs.stream().collect(Collectors.toMap(
				Program::getId,
				program -> teams.getOrDefault(program.getId(), List.of(nova, vega)).stream()
						.map(organization -> startup(program, organization))
						.toList()));
		return new Snapshot(
				TODAY,
				NOW,
				Map.of(),
				Map.of(),
				startups,
				Map.of(),
				Map.of(),
				mentorships,
				Map.of(),
				List.of(meetings).stream()
						.collect(Collectors.groupingBy(meeting -> meeting.getOrganization().getId())),
				Map.of(),
				Set.of(),
				Map.of(),
				acceptedRequests);
	}

	private static Instant at(LocalDate day, int hour, int minute) {
		return LocalDateTime.of(day, LocalTime.of(hour, minute)).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	}

	private static Meeting meeting(AppUser mentor, Organization organization, Instant at) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor);
		meeting.setOrganization(organization);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meeting;
	}

	private static MentorshipRequest request(
			AppUser mentor,
			Organization organization,
			Program program,
			MentorshipRequestFormat format) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setMentor(mentor);
		request.setOrganization(organization);
		request.setProgram(program);
		request.setMentorshipFormat(format);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return request;
	}

	private static MeetingFeedback feedback(Meeting meeting, AppUser author, List<Integer> ratings, String note) {
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setId(UUID.randomUUID());
		feedback.setMeeting(meeting);
		feedback.setAuthor(author);
		feedback.setRatings(ratings);
		feedback.setBenefits(List.of(note));
		feedback.setCreatedAt(NOW);
		return feedback;
	}

	private static ProgramStartup startup(Program program, Organization organization) {
		ProgramStartup startup = new ProgramStartup();
		startup.setProgramId(program.getId());
		startup.setOrganizationId(organization.getId());
		return startup;
	}

	private static Organization organization(String name) {
		Organization organization = new Organization();
		organization.setId(UUID.randomUUID());
		organization.setName(name);
		return organization;
	}

	private static Program program(String name) {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName(name);
		program.setCreatedBy(COORDINATOR_ID);
		return program;
	}

	private static AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setRole(role);
		return user;
	}
}
