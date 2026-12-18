package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.MeetingCapPeriod;
import com.dps.teknokent.domain.MentorRequestBlock;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MeetingsFullResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramRepository;

@ExtendWith(MockitoExtension.class)
class MentorIntakeServiceTest {

	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000005a1");
	private static final UUID TERRA = UUID.fromString("00000000-0000-0000-0000-000000000301");
	private static final UUID LUMEN = UUID.fromString("00000000-0000-0000-0000-000000000302");

	@Mock
	private MentorMeetingCapService mentorMeetingCapService;
	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private MenteeProgramService menteeProgramService;
	@Mock
	private CoordinatorProgramService coordinatorProgramService;
	@Mock
	private ProgramRepository programRepository;
	@Mock
	private MentorProfileRepository mentorProfileRepository;
	@Mock
	private MentorshipRepository mentorshipRepository;
	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;

	@InjectMocks
	private MentorIntakeService service;

	private final AppUser mentor = user(UserRole.MENTOR);
	private final AppUser otherMentor = user(UserRole.MENTOR);
	private final AppUser mentee = user(UserRole.MENTEE);
	private final Organization startup = new Organization();

	@BeforeEach
	void setUp() {
		startup.setId(UUID.randomUUID());
		mentee.setOrganization(startup);
		lenient().when(domainLookupService.requireUser(mentee.getId())).thenReturn(mentee);
		Program program = new Program();
		program.setId(PROGRAM_ID);
		program.setDefaultMentorCapacity(2);
		lenient().when(programRepository.findById(PROGRAM_ID)).thenReturn(Optional.of(program));
	}

	@Test
	void aMentorTakesNewStartupsInAProgramUntilTheirLimit() {
		ownLimits(profile(mentor, 2));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));
		assertThat(service.takesNewStartups(mentor.getId(), PROGRAM_ID)).isTrue();

		teams(Map.of(mentor.getId(), Set.of(TERRA, LUMEN)));
		assertThat(service.takesNewStartups(mentor.getId(), PROGRAM_ID)).isFalse();
	}

	@Test
	void aMentorAtTheirOwnLimitRefusesANewStartupInWordsAndWithACode() {
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));

		assertThatThrownBy(() -> service.requireOpen(mentor.getId(), startup, Optional.of(PROGRAM_ID)))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("MENTOR_FULL"))
				.hasMessageContaining("yeni");
	}

	@Test
	void aMentorsOwnLimitWinsOverTheProgramsDefault() {
		ownLimits(profile(mentor, 3));
		teams(Map.of(mentor.getId(), Set.of(TERRA, LUMEN)));

		assertOpen(Optional.of(PROGRAM_ID));
	}

	@Test
	void withoutALimitOfTheirOwnTheProgramsDefaultApplies() {
		ownLimits(profile(mentor, null));
		teams(Map.of(mentor.getId(), Set.of(TERRA, LUMEN)));

		assertFull(Optional.of(PROGRAM_ID));
	}

	@Test
	void withoutALimitOfTheirOwnAMentorIsNeverFullForAStartupOutsideEveryProgram() {
		ownLimits(profile(mentor, null));
		teams(Map.of(mentor.getId(), Set.of(TERRA, LUMEN)));

		assertOpen(Optional.empty());
	}

	@Test
	void aMentorOverTheirLimitIsFullToo() {
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(TERRA, LUMEN)));

		assertFull(Optional.empty());
	}

	@Test
	void aStartupAmongTheMentorsTeamsCanAlwaysAskAgain() {
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(startup.getId())));

		assertOpen(Optional.of(PROGRAM_ID));
	}

	@Test
	void aStartupWithAPausedMentorshipCanAskAgain() {
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));
		mentorships(MentorshipStatus.PAUSED);

		assertOpen(Optional.of(PROGRAM_ID));
	}

	@ParameterizedTest
	@EnumSource(value = MentorshipStatus.class, names = { "PLANNED", "ACTIVE",
			"PAUSED" }, mode = EnumSource.Mode.EXCLUDE)
	void aStartupWhoseMentorshipEndedCountsAsNew(MentorshipStatus ended) {
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));
		mentorships(ended);

		assertFull(Optional.of(PROGRAM_ID));
	}

	@Test
	void aStartupOutsideEveryProgramWithAnAcceptedRequestCanAskAgain() {
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));
		MentorshipRequest accepted = new MentorshipRequest();
		accepted.setMentor(mentor);
		when(mentorshipRequestRepository.findByOrganizationIdInAndStatus(List.of(startup.getId()),
				MentorshipRequestStatus.ACCEPTED)).thenReturn(List.of(accepted));

		assertOpen(Optional.empty());
	}

	@Test
	void aStudentsPersonalTeamIsNotHeldToTheStartupLimit() {
		startup.setPersonal(true);

		assertOpen(Optional.of(PROGRAM_ID));
		verifyNoInteractions(coordinatorProgramService);
	}

	@Test
	void aMentorWhoPausedRequestsRefusesANewStartupEvenWithRoom() {
		ownLimits(paused(profile(mentor, 5)));
		teams(Map.of());

		assertThatThrownBy(() -> service.requireOpen(mentor.getId(), startup, Optional.of(PROGRAM_ID)))
				.isInstanceOfSatisfying(ConflictException.class,
						refusal -> assertThat(refusal.code()).isEqualTo("MENTOR_PAUSED"))
				.hasMessageContaining("yeni talep almıyor");
	}

	@Test
	void aMentorWhoIsPausedAndFullReadsAsPaused() {
		ownLimits(paused(profile(mentor, 1)));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));

		assertThat(service.markedFor(mentee.getId(), shown(mentor)).requestBlock())
				.isEqualTo(MentorRequestBlock.PAUSED);
	}

	@Test
	void aPausedMentorsOwnStartupCanAskAgain() {
		ownLimits(paused(profile(mentor, 5)));
		teams(Map.of(mentor.getId(), Set.of(startup.getId())));

		assertOpen(Optional.of(PROGRAM_ID));
	}

	@Test
	void theMentorTurnsRequestsOffAndBackOn() {
		MentorProfile profile = profile(mentor, 5);
		when(mentorProfileRepository.findOneById(mentor.getId())).thenReturn(Optional.of(profile));
		when(mentorProfileRepository.save(profile)).thenReturn(profile);
		assertThat(service.findPause(mentor.getId()).paused()).isFalse();

		assertThat(service.updatePause(mentor.getId(), true).paused()).isTrue();
		assertThat(service.findPause(mentor.getId()).paused()).isTrue();
		assertThat(service.updatePause(mentor.getId(), false).paused()).isFalse();
	}

	@Test
	void someoneWithoutAMentorProfileHasNothingToPause() {
		when(mentorProfileRepository.findOneById(mentee.getId())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.updatePause(mentee.getId(), true))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void aMenteeSeesWhichMentorsAreFull() {
		ownLimits(profile(mentor, 1), profile(otherMentor, 2));
		teams(Map.of(mentor.getId(), Set.of(TERRA), otherMentor.getId(), Set.of(TERRA)));
		when(menteeProgramService.programOf(mentee)).thenReturn(Optional.of(PROGRAM_ID));

		assertThat(service.markedFor(mentee.getId(), List.of(shown(mentor), shown(otherMentor))))
				.extracting(MentorProfileResponse::requestBlock)
				.containsExactly(MentorRequestBlock.FULL, null);
		assertThat(service.markedFor(mentee.getId(), shown(mentor)).requestBlock()).isEqualTo(MentorRequestBlock.FULL);
	}

	@Test
	void aMenteeWithoutAStartupYetSeesWhichMentorsAreFull() {
		mentee.setOrganization(null);
		ownLimits(profile(mentor, 1));
		teams(Map.of(mentor.getId(), Set.of(TERRA)));

		assertThat(service.markedFor(mentee.getId(), shown(mentor)).requestBlock()).isEqualTo(MentorRequestBlock.FULL);
	}

	@Test
	void aStudentWhosePersonalTeamIsYetToBeMadeSeesNoMentorAsFull() {
		mentee.setOrganization(null);
		when(menteeProgramService.inIndividualProgram(mentee)).thenReturn(true);

		assertThat(service.markedFor(mentee.getId(), shown(mentor)).requestBlock()).isNull();
		verifyNoInteractions(coordinatorProgramService);
	}

	@Test
	void aMenteeSeesWhichMentorsHaveAFullWeekAndWhenTheyMeetAgain() {
		MeetingsFullResponse full = new MeetingsFullResponse(MeetingCapPeriod.WEEK, LocalDate.of(2026, 12, 21));
		when(mentorMeetingCapService.fullNowForStartups(List.of(mentor.getId(), otherMentor.getId())))
				.thenReturn(Map.of(mentor.getId(), full));

		assertThat(service.markedFor(mentee.getId(), List.of(shown(mentor), shown(otherMentor))))
				.extracting(MentorProfileResponse::meetingsFull, MentorProfileResponse::requestBlock)
				.containsExactly(tuple(full, null), tuple(null, null));
	}

	@Test
	void aStudentWhosePersonalTeamIsYetToBeMadeStillSeesAFullMonth() {
		mentee.setOrganization(null);
		when(menteeProgramService.inIndividualProgram(mentee)).thenReturn(true);
		MeetingsFullResponse full = new MeetingsFullResponse(MeetingCapPeriod.MONTH, null);
		when(mentorMeetingCapService.fullNowForStartups(List.of(mentor.getId())))
				.thenReturn(Map.of(mentor.getId(), full));

		assertThat(service.markedFor(mentee.getId(), shown(mentor)).meetingsFull()).isEqualTo(full);
	}

	@ParameterizedTest
	@EnumSource(value = UserRole.class, names = { "MENTOR", "COORDINATOR", "ADMIN" })
	void nothingIsMarkedForSomeoneWhoSendsNoRequests(UserRole role) {
		AppUser reader = user(role);
		when(domainLookupService.requireUser(reader.getId())).thenReturn(reader);

		MentorProfileResponse marked = service.markedFor(reader.getId(), shown(mentor));
		assertThat(marked.requestBlock()).isNull();
		assertThat(marked.meetingsFull()).isNull();
		verifyNoInteractions(coordinatorProgramService, mentorMeetingCapService);
	}

	@Test
	void anEmptyListAsksNothing() {
		assertThat(service.markedFor(mentee.getId(), List.of())).isEmpty();
		verifyNoInteractions(domainLookupService, coordinatorProgramService);
	}

	private void assertOpen(Optional<UUID> programId) {
		assertThatCode(() -> service.requireOpen(mentor.getId(), startup, programId)).doesNotThrowAnyException();
	}

	private void assertFull(Optional<UUID> programId) {
		assertThatThrownBy(() -> service.requireOpen(mentor.getId(), startup, programId))
				.isInstanceOf(ConflictException.class);
	}

	private void ownLimits(MentorProfile... profiles) {
		when(mentorProfileRepository.findAllById(any())).thenReturn(Arrays.asList(profiles));
	}

	private void teams(Map<UUID, Set<UUID>> teams) {
		when(coordinatorProgramService.mentorTeams(anyCollection())).thenReturn(teams);
	}

	private void mentorships(MentorshipStatus status) {
		Mentorship mentorship = new Mentorship();
		mentorship.setMentor(mentor);
		mentorship.setStatus(status);
		when(mentorshipRepository.findByOrganizationIdIn(eq(List.of(startup.getId())))).thenReturn(List.of(mentorship));
	}

	private static MentorProfileResponse shown(AppUser mentor) {
		return MentorProfileResponse.fromEntity(profile(mentor, null));
	}

	private static MentorProfile profile(AppUser mentor, Integer limit) {
		MentorProfile profile = new MentorProfile();
		profile.setId(mentor.getId());
		profile.setUser(mentor);
		profile.setMenteeCapacity(limit);
		return profile;
	}

	private static MentorProfile paused(MentorProfile profile) {
		profile.setRequestsPaused(true);
		return profile;
	}

	private static AppUser user(UserRole role) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setRole(role);
		return user;
	}
}
