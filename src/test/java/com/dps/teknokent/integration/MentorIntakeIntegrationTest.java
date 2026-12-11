package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * A mentor at their mentee limit, or with new requests paused: every list a mentee picks from marks them, and sending
 * the request is refused. Both hold back only a startup the mentor does not work with yet, and neither the mentor's
 * answer to a request that was already waiting nor a coordinator's match.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MentorIntakeIntegrationTest {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private MentorProfileRepository mentorProfileRepository;
	@Autowired
	private MentorshipRepository mentorshipRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;

	private AppUser admin;
	private AppUser full;
	private AppUser roomy;
	private AppUser working;
	private AppUser asking;
	private Program program;

	@BeforeEach
	void setUp() {
		admin = user("Admin Kişi", UserRole.ADMIN);
		program = program(admin);
		full = mentor("Deniz Yılmaz", 1);
		roomy = mentor("Ece Kaya", 5);
		working = founder("Terra");
		asking = founder("Lumen");
		mentorship(working, full);
	}

	@Test
	void everyListAMenteePicksFromMarksTheFullMentor() throws Exception {
		MentorshipRequest declined = request(asking, roomy, MentorshipRequestStatus.DECLINED);

		as(asking, get("/api/mentors")).andExpect(status().isOk())
				.andExpect(jsonPath(blockOf(full, "$"), contains("FULL")))
				.andExpect(jsonPath(blockOf(roomy, "$"), contains(nullValue())));
		as(asking, get("/api/mentors/{id}", full.getId())).andExpect(jsonPath("$.requestBlock").value("FULL"));
		as(asking, get("/api/mentorship-requests/{id}/alternatives", declined.getId())).andExpect(status().isOk())
				.andExpect(jsonPath(blockOf(full, "$"), contains("FULL")));
	}

	@Test
	void theMentorsOwnStartupSeesThemAsOpen() throws Exception {
		as(working, get("/api/mentors/{id}", full.getId())).andExpect(status().isOk())
				.andExpect(jsonPath("$.requestBlock").value(nullValue()));
	}

	@Test
	void theRecommendationsLeaveTheFullMentorOut() throws Exception {
		as(asking, post("/api/mentor-recommendations").contentType(MediaType.APPLICATION_JSON).content("""
				{"supportArea":"Pazar","summary":"Pazar araştırması","urgency":"THIS_WEEK",
				"mentorshipFormat":"SINGLE_MEETING","meetingMode":"ONLINE"}""")).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", contains(roomy.getId().toString())));
	}

	@Test
	void aNewStartupsRequestToTheFullMentorIsRefusedAndNotSaved() throws Exception {
		send(asking, full).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("MENTOR_FULL"))
				.andExpect(jsonPath("$.message", containsString("mentor")));

		assertThat(mentorshipRequestRepository.findByOrganizationIdOrderByCreatedAtDesc(
				asking.getOrganization().getId())).isEmpty();
	}

	@Test
	void aMentorWithRoomAndTheFullMentorsOwnStartupGoThrough() throws Exception {
		send(asking, roomy).andExpect(status().isCreated());
		send(working, full).andExpect(status().isCreated());
	}

	@Test
	void theFullMentorStillAnswersARequestThatWasAlreadyWaiting() throws Exception {
		MentorshipRequest waiting = request(asking, full, MentorshipRequestStatus.PENDING);

		accept(waiting, full)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("ACCEPTED"));
	}

	@Test
	void aCoordinatorStillMatchesATeamWithTheFullMentor() throws Exception {
		join(full, asking);

		as(admin, post("/api/coordinator/programs/{id}/matching", program.getId())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"organizationId":"%s","mentorId":"%s"}""".formatted(asking.getOrganization().getId(),
						full.getId())))
				.andExpect(status().is2xxSuccessful());

		assertThat(mentorshipRepository.findByOrganizationIdIn(List.of(asking.getOrganization().getId())))
				.singleElement()
				.satisfies(match -> assertThat(match.getMentor().getId()).isEqualTo(full.getId()));
	}

	@Test
	void aMentorWithoutALimitOfTheirOwnIsHeldToTheAskingStartupsProgram() throws Exception {
		AppUser unlimited = mentor("Ada Er", null);
		mentorship(working, unlimited);
		send(asking, unlimited).andExpect(status().isCreated());

		AppUser inProgram = founder("Kavun");
		join(unlimited, inProgram);
		send(inProgram, unlimited).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("MENTOR_FULL"));
	}

	@Test
	void aPausedMentorTakesNoNewStartupUntilTheyTurnItBackOn() throws Exception {
		pause(roomy, true).andExpect(status().isOk()).andExpect(jsonPath("$.paused").value(true));

		as(asking, get("/api/mentors")).andExpect(jsonPath(blockOf(roomy, "$"), contains("PAUSED")));
		send(asking, roomy).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("MENTOR_PAUSED"));

		pause(roomy, false).andExpect(status().isOk()).andExpect(jsonPath("$.paused").value(false));
		send(asking, roomy).andExpect(status().isCreated());
	}

	@Test
	void aPausedMentorKeepsTheirOwnStartupsAndTheRequestsAlreadyWaiting() throws Exception {
		MentorshipRequest waiting = request(asking, roomy, MentorshipRequestStatus.PENDING);
		mentorship(working, roomy);
		pause(roomy, true).andExpect(status().isOk());

		send(working, roomy).andExpect(status().isCreated());
		accept(waiting, roomy).andExpect(status().isOk());
	}

	@Test
	void savingTheProfileMeanwhileDoesNotTurnThePauseOff() {
		MentorProfile openInAnotherTab = mentorProfileRepository.findById(roomy.getId()).orElseThrow();
		mentorProfileRepository.flush();
		jdbcTemplate.update("UPDATE mentor_profile SET requests_paused = TRUE WHERE user_id = ?", roomy.getId());

		openInAnotherTab.setCompany("Yeni Şirket");
		mentorProfileRepository.saveAndFlush(openInAnotherTab);

		assertThat(jdbcTemplate.queryForObject("SELECT requests_paused FROM mentor_profile WHERE user_id = ?",
				Boolean.class, roomy.getId())).isTrue();
	}

	private ResultActions accept(MentorshipRequest request, AppUser mentor) throws Exception {
		return as(mentor, patch("/api/mentorship-requests/{id}/decision", request.getId())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"mentorId":"%s","status":"ACCEPTED","message":"Görüşelim"}""".formatted(mentor.getId())));
	}

	private ResultActions pause(AppUser mentor, boolean paused) throws Exception {
		return as(mentor, put("/api/mentors/{id}/request-pause", mentor.getId())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"paused\": " + paused + "}"));
	}

	private static String blockOf(AppUser mentor, String list) {
		return list + "[?(@.id == '" + mentor.getId() + "')].requestBlock";
	}

	private ResultActions send(AppUser founder, AppUser mentor) throws Exception {
		return as(founder, post("/api/mentorship-requests").contentType(MediaType.APPLICATION_JSON).content("""
				{"mentorId":"%s","requestedForName":"Takım","supportArea":"Pazar","summary":"Pazar araştırması",
				"urgency":"THIS_WEEK","mentorshipFormat":"SINGLE_MEETING","meetingMode":"ONLINE"}"""
				.formatted(mentor.getId())));
	}

	private ResultActions as(AppUser caller,
			MockHttpServletRequestBuilder call) throws Exception {
		return mockMvc.perform(call.with(authentication(new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(caller.getId(), caller.getEmail(), caller.getRole(), caller.getStatus(),
						"mentor-intake-test-uid"),
				null, List.of()))));
	}

	private void mentorship(AppUser founder, AppUser mentor) {
		Mentorship mentorship = new Mentorship();
		mentorship.setMentor(mentor);
		mentorship.setOrganization(founder.getOrganization());
		mentorship.setStatus(MentorshipStatus.ACTIVE);
		mentorship.setStartDate(LocalDate.of(2026, 3, 1));
		mentorshipRepository.saveAndFlush(mentorship);
	}

	private MentorshipRequest request(AppUser founder, AppUser to, MentorshipRequestStatus requestStatus) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(founder);
		request.setMentor(to);
		request.setOrganization(founder.getOrganization());
		request.setRequestedForName(founder.getOrganization().getName());
		request.setSupportArea("Pazar");
		request.setSummary("Pazar araştırması");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(requestStatus);
		return mentorshipRequestRepository.saveAndFlush(request);
	}

	private void join(AppUser mentor, AppUser founder) {
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(mentor.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		membership.setCreatedAt(Instant.now());
		membership.setDecidedAt(Instant.now());
		programMentorRepository.saveAndFlush(membership);
		ProgramStartup joined = new ProgramStartup();
		joined.setId(UUID.randomUUID());
		joined.setProgramId(program.getId());
		joined.setOrganizationId(founder.getOrganization().getId());
		joined.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(joined);
	}

	private AppUser mentor(String name, Integer limit) {
		AppUser saved = user(name, UserRole.MENTOR);
		MentorProfile profile = MentorProfile.blankFor(saved, 1);
		profile.setMenteeCapacity(limit);
		mentorProfileRepository.saveAndFlush(profile);
		return saved;
	}

	private AppUser founder(String startup) {
		AppUser founder = user(startup + " Kurucusu", UserRole.MENTEE);
		Organization team = new Organization();
		team.setName(startup);
		team.setFounder(founder);
		founder.setOrganization(organizationRepository.saveAndFlush(team));
		return userRepository.saveAndFlush(founder);
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@mentor-intake.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private Program program(AppUser createdBy) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName("Build");
		created.setCreatedBy(createdBy.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setDefaultMentorCapacity(1);
		return programRepository.saveAndFlush(created);
	}
}
