package com.dps.teknokent.integration;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hamcrest.Matcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * A mentor's e-mail in the directory and on their profile, per caller: the mentor, admins and the coordinators of
 * the mentor's programs get it; other mentors and mentees, in a program or not, get null. The same holds for the
 * recommendations and a request's alternative mentors.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MentorDirectoryEmailIntegrationTest {

	private static final String DIRECTORY = "/api/mentors";
	private static final String PROFILE = "/api/mentors/{id}";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private MentorProfileRepository mentorProfileRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;

	private AppUser admin;
	private AppUser mentor;
	private Program program;

	@BeforeEach
	void setUp() {
		admin = user("Admin Kişi", UserRole.ADMIN);
		mentor = mentor("Deniz Yılmaz");
		program = program("Build", admin);
		accept(mentor, program);
	}

	@Test
	void anotherMentorGetsNoEmail() throws Exception {
		assertNoEmail(mentor("Ece Kaya"));
	}

	@Test
	void aMenteeOutsideEveryProgramGetsNoEmail() throws Exception {
		assertNoEmail(user("Mert Can", UserRole.MENTEE));
	}

	@Test
	void aMenteeInTheMentorsProgramGetsNoEmail() throws Exception {
		AppUser mentee = user("Selin Ak", UserRole.MENTEE);
		mentee.setProgramId(program.getId());
		userRepository.saveAndFlush(mentee);

		directoryAs(mentee).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].id", contains(mentor.getId().toString())))
				.andExpect(jsonPath("$[0].email", nullValue()));
		profileAs(mentee).andExpect(status().isOk()).andExpect(jsonPath("$.email", nullValue()));
	}

	@Test
	void theMentorGetsTheirOwnEmail() throws Exception {
		assertEmail(mentor);
	}

	@Test
	void anAdminGetsTheEmail() throws Exception {
		assertEmail(admin);
	}

	@Test
	void aCoordinatorOfTheMentorsProgramGetsTheEmail() throws Exception {
		AppUser coordinator = user("Koordinatör Bir", UserRole.COORDINATOR);
		coordinate(program, coordinator);

		assertEmail(coordinator);
	}

	@Test
	void theCoordinatorWhoCreatedTheMentorsProgramGetsTheEmail() throws Exception {
		AppUser creator = user("Koordinatör İki", UserRole.COORDINATOR);
		accept(mentor, program("Explore", creator));

		assertEmail(creator);
	}

	@Test
	void aCoordinatorOfAnotherProgramGetsNoEmail() throws Exception {
		AppUser coordinator = user("Koordinatör Üç", UserRole.COORDINATOR);
		coordinate(program("Growth Camp", admin), coordinator);

		assertNoEmail(coordinator);
	}

	@Test
	void aMentorOnlyAskingToJoinAProgramStaysWithoutEmailForItsCoordinator() throws Exception {
		AppUser coordinator = user("Koordinatör Dört", UserRole.COORDINATOR);
		Program applied = program("Pending", admin);
		coordinate(applied, coordinator);
		AppUser applicant = mentor("Ada Er");
		membership(applicant, applied, ProgramMentorStatus.PENDING);

		mockMvc.perform(get(PROFILE, applicant.getId()).with(authentication(signedIn(coordinator))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email", nullValue()));
	}

	@Test
	void aMenteeGetsRecommendedMentorsWithoutEmails() throws Exception {
		AppUser mentee = user("Mert Can", UserRole.MENTEE);
		String body = """
				{"supportArea":"Pazar","summary":"Pazar araştırması","urgency":"THIS_WEEK",
				"mentorshipFormat":"SINGLE_MEETING","meetingMode":"ONLINE"}""";

		mockMvc.perform(post("/api/mentor-recommendations").with(authentication(signedIn(mentee)))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isOk())
				.andExpect(emailInDirectory(nullValue()));
	}

	@Test
	void aMenteeGetsAlternativeMentorsWithoutEmails() throws Exception {
		AppUser founder = user("Selin Ak", UserRole.MENTEE);
		Organization team = new Organization();
		team.setName("Team TNT");
		team.setFounder(founder);
		team = organizationRepository.saveAndFlush(team);
		founder.setOrganization(team);
		userRepository.saveAndFlush(founder);
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(founder);
		request.setMentor(mentor("Ece Kaya"));
		request.setOrganization(team);
		request.setRequestedForName(team.getName());
		request.setSupportArea("Pazar");
		request.setSummary("Pazar araştırması");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.DECLINED);
		request = mentorshipRequestRepository.saveAndFlush(request);

		mockMvc.perform(get("/api/mentorship-requests/{id}/alternatives", request.getId())
				.with(authentication(signedIn(founder))))
				.andExpect(status().isOk())
				.andExpect(emailInDirectory(nullValue()));
	}

	private void assertNoEmail(AppUser caller) throws Exception {
		directoryAs(caller).andExpect(status().isOk()).andExpect(emailInDirectory(nullValue()));
		profileAs(caller).andExpect(status().isOk()).andExpect(jsonPath("$.email", nullValue()));
	}

	private void assertEmail(AppUser caller) throws Exception {
		directoryAs(caller).andExpect(status().isOk())
				.andExpect(emailInDirectory(equalTo(mentor.getEmail())));
		profileAs(caller).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(mentor.getEmail()));
	}

	private ResultMatcher emailInDirectory(Matcher<? super String> email) {
		return jsonPath("$[?(@.id == '" + mentor.getId() + "')].email", contains(email));
	}

	private ResultActions directoryAs(AppUser caller) throws Exception {
		return mockMvc.perform(get(DIRECTORY).with(authentication(signedIn(caller))));
	}

	private ResultActions profileAs(AppUser caller) throws Exception {
		return mockMvc.perform(get(PROFILE, mentor.getId()).with(authentication(signedIn(caller))));
	}

	private AppUser mentor(String name) {
		AppUser saved = user(name, UserRole.MENTOR);
		mentorProfileRepository.saveAndFlush(MentorProfile.blankFor(saved, 1));
		return saved;
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@mentor-directory.test");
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

	private void accept(AppUser member, Program joined) {
		membership(member, joined, ProgramMentorStatus.ACCEPTED);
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

	private void coordinate(Program coordinated, AppUser user) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(user.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "mentor-directory-test-uid"), null,
				List.of());
	}
}
