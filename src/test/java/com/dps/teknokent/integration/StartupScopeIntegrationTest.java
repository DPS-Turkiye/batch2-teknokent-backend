package com.dps.teknokent.integration;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMentorshipRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * Which startups each role gets through GET /api/organizations and GET /api/programs (Trello #141): two programs,
 * A and B, each run by its own coordinator and holding one startup. A coordinator gets only their own program's
 * startup, a mentor only the startups of the pools they are accepted in, an admin every startup, a mentee none.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StartupScopeIntegrationTest {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Autowired
	private MentorshipRepository mentorshipRepository;

	private AppUser admin;
	private AppUser coordinatorA;
	private AppUser coordinatorB;
	private Program programA;
	private Program programB;
	private Organization startupA;
	private Organization startupB;

	@BeforeEach
	void setUp() {
		admin = user("Admin Kişi", UserRole.ADMIN);
		coordinatorA = user("Koordinatör A", UserRole.COORDINATOR);
		coordinatorB = user("Koordinatör B", UserRole.COORDINATOR);
		programA = program("Program A", coordinatorA);
		programB = program("Program B", admin);
		coordinate(programB, coordinatorB);
		startupA = startupIn(programA, "Girişim A");
		startupB = startupIn(programB, "Girişim B");
	}

	@Test
	void aCoordinatorListsOnlyTheStartupsOfTheProgramTheyRun() throws Exception {
		organizationsAs(coordinatorA).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(startupA))));
		organizationsAs(coordinatorB).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(startupB))));
	}

	@Test
	void aCoordinatorGetsOnlyTheirProgramWithItsStartupFromTheProgramList() throws Exception {
		programsAs(coordinatorA).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(programA))))
				.andExpect(jsonPath("$[0].startups[*].id", containsInAnyOrder(id(startupA))));
	}

	@Test
	void aCoordinatorIsRefusedTheOtherProgramsStartupAndProgram() throws Exception {
		mockMvc.perform(get("/api/organizations/{id}", startupB.getId()).with(authentication(signedIn(coordinatorA))))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/programs/{id}", programB.getId()).with(authentication(signedIn(coordinatorA))))
				.andExpect(status().isBadRequest());
	}

	@Test
	void aCoordinatorAddedToTheOtherProgramListsItsStartupToo() throws Exception {
		coordinate(programB, coordinatorA);

		organizationsAs(coordinatorA).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(startupA), id(startupB))));
	}

	@Test
	void anAdminListsEveryStartup() throws Exception {
		organizationsAs(admin).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", hasItems(id(startupA), id(startupB))));
	}

	@Test
	void aMenteeGetsNoStartupList() throws Exception {
		organizationsAs(user("Mert Can", UserRole.MENTEE)).andExpect(status().isForbidden());
	}

	@Test
	void aMentorListsOnlyTheStartupsOfThePoolTheyAreAcceptedIn() throws Exception {
		AppUser mentor = user("Deniz Yılmaz", UserRole.MENTOR);
		membership(mentor, programA, ProgramMentorStatus.ACCEPTED);
		membership(mentor, programB, ProgramMentorStatus.PENDING);

		organizationsAs(mentor).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(startupA))));
		programsAs(mentor).andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.id == '%s')].startups[*].id".formatted(programA.getId()),
						containsInAnyOrder(id(startupA))))
				.andExpect(jsonPath("$[?(@.id == '%s')].startups[*]".formatted(programB.getId()), empty()));
	}

	@Test
	void aMentorListsTheStartupsOfTheirLiveRequestsAndOngoingMentorshipsOnly() throws Exception {
		AppUser mentor = user("Deniz Yılmaz", UserRole.MENTOR);
		Organization pending = startupIn(programB, "Bekleyen Talep");
		Organization declined = startupIn(programB, "Reddedilen Talep");
		Organization active = startupIn(programB, "Süren Mentorluk");
		Organization completed = startupIn(programB, "Biten Mentorluk");
		request(mentor, pending, MentorshipRequestStatus.PENDING);
		request(mentor, declined, MentorshipRequestStatus.DECLINED);
		mentorship(mentor, active, MentorshipStatus.ACTIVE);
		mentorship(mentor, completed, MentorshipStatus.COMPLETED);

		organizationsAs(mentor).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(pending), id(active))));
	}

	@Test
	void aCoordinatorWhoAlsoMentorsListsBothReaches() throws Exception {
		coordinatorA.grant(UserRole.MENTOR, PermissionSource.ADMIN, Instant.now());
		userRepository.saveAndFlush(coordinatorA);
		membership(coordinatorA, programB, ProgramMentorStatus.ACCEPTED);

		organizationsAs(coordinatorA).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", containsInAnyOrder(id(startupA), id(startupB))));
	}

	@Test
	void aMentorInNoPoolListsNoStartupAndAskingToJoinShowsNone() throws Exception {
		AppUser mentor = user("Ece Kaya", UserRole.MENTOR);

		organizationsAs(mentor).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
		mockMvc.perform(post("/api/programs/{id}/mentor-requests", programB.getId())
				.with(authentication(signedIn(mentor))))
				.andExpect(status().is2xxSuccessful())
				.andExpect(jsonPath("$.startups", empty()));
	}

	@Test
	void aMentorStartsAMentorshipOnlyWithAStartupInTheirPool() throws Exception {
		AppUser mentor = user("Deniz Yılmaz", UserRole.MENTOR);
		membership(mentor, programA, ProgramMentorStatus.ACCEPTED);

		startMentorship(mentor, startupB.getId()).andExpect(status().isForbidden());
		startMentorship(mentor, UUID.randomUUID()).andExpect(status().isForbidden());
		startMentorship(mentor, startupA.getId()).andExpect(status().isCreated());
	}

	private ResultActions startMentorship(AppUser mentor, UUID startupId) throws Exception {
		String body = """
				{"organizationId":"%s","status":"ACTIVE","startDate":"2026-12-08","daysPerWeek":1}"""
				.formatted(startupId);
		return mockMvc.perform(post("/api/mentorships").with(authentication(signedIn(mentor)))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	private ResultActions organizationsAs(AppUser caller) throws Exception {
		return mockMvc.perform(get("/api/organizations").with(authentication(signedIn(caller))));
	}

	private ResultActions programsAs(AppUser caller) throws Exception {
		return mockMvc.perform(get("/api/programs").with(authentication(signedIn(caller))));
	}

	private static String id(Organization organization) {
		return organization.getId().toString();
	}

	private static String id(Program program) {
		return program.getId().toString();
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@startup-scope.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name, AppUser createdBy) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(createdBy.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		return programRepository.saveAndFlush(created);
	}

	private Organization startupIn(Program program, String name) {
		Organization organization = new Organization();
		organization.setName(name);
		Organization saved = organizationRepository.saveAndFlush(organization);
		ProgramStartup row = new ProgramStartup();
		row.setId(UUID.randomUUID());
		row.setProgramId(program.getId());
		row.setOrganizationId(saved.getId());
		row.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(row);
		return saved;
	}

	private void request(AppUser mentor, Organization startup, MentorshipRequestStatus requestStatus) {
		AppUser founder = user("Kurucu " + startup.getName(), UserRole.MENTEE);
		founder.setOrganization(startup);
		userRepository.saveAndFlush(founder);
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(founder);
		request.setMentor(mentor);
		request.setOrganization(startup);
		request.setRequestedForName(startup.getName());
		request.setSupportArea("Pazar");
		request.setSummary("Pazar araştırması");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(requestStatus);
		mentorshipRequestRepository.saveAndFlush(request);
	}

	private void mentorship(AppUser mentor, Organization startup, MentorshipStatus mentorshipStatus) {
		mentorshipRepository.saveAndFlush(Mentorship.fromRequest(new CreateMentorshipRequest(mentor.getId(),
				startup.getId(), mentorshipStatus, LocalDate.of(2026, 11, 2), null, 1, null), mentor, startup));
	}

	private void coordinate(Program coordinated, AppUser user) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(user.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
	}

	private void membership(AppUser member, Program joined, ProgramMentorStatus membershipStatus) {
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(joined.getId());
		membership.setMentorId(member.getId());
		membership.setStatus(membershipStatus);
		membership.setInvitedBy(ProgramMentorInvitedBy.MENTOR);
		membership.setCreatedAt(Instant.now());
		if (membershipStatus == ProgramMentorStatus.ACCEPTED) {
			membership.setDecidedAt(Instant.now());
		}
		programMentorRepository.saveAndFlush(membership);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "startup-scope-test-uid"), null,
				List.of());
	}
}
