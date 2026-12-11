package com.dps.teknokent.integration;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * Who gets a person's phone number in an answer (Trello #106): admins for everyone, a coordinator for the people in
 * the programs they run, the person themself. Two programs, A and B, each with its own coordinator. For every other
 * role each endpoint that describes a person is read and its whole body searched for the number, so a field added
 * under another name is caught too.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PersonPhoneIntegrationTest {

	private static final String PHONE = "+905550000106";
	private static final String SUMMARY = "/api/users/{id}/summary";
	private static final String PROFILE = "/api/users/{id}/profile";
	private static final List<String> PERSON_READS = List.of(SUMMARY, PROFILE, "/api/users/{id}",
			"/api/users/{id}/public-profile", "/api/users/{id}/team-history", "/api/mentors/{id}");

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private MentorProfileRepository mentorProfileRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;

	private AppUser admin;
	private AppUser coordinatorA;
	private AppUser coordinatorB;
	private Program programA;
	private Organization startupA;
	private AppUser mentee;
	private AppUser mentor;

	@BeforeEach
	void setUp() {
		admin = user("Admin Kişi", UserRole.ADMIN);
		coordinatorA = user("Koordinatör A", UserRole.COORDINATOR);
		coordinatorB = user("Koordinatör B", UserRole.COORDINATOR);
		programA = program("Program A", coordinatorA);
		program("Program B", coordinatorB);
		startupA = startupIn(programA, "Girişim A");
		mentee = withPhone(member("Girişimci Kişi", startupA));
		mentor = withPhone(mentorIn(programA, "Mentor Kişi"));
	}

	@Test
	void anAdminGetsEveryonesPhone() throws Exception {
		for (AppUser person : List.of(mentee, mentor)) {
			read(SUMMARY, admin, person).andExpect(status().isOk()).andExpect(jsonPath("$.phone").value(PHONE));
		}
	}

	@Test
	void aCoordinatorGetsThePhoneOfPeopleInTheProgramTheyRun() throws Exception {
		for (AppUser person : List.of(mentee, mentor)) {
			read(SUMMARY, coordinatorA, person).andExpect(status().isOk())
					.andExpect(jsonPath("$.phone").value(PHONE));
		}
	}

	@Test
	void aCoordinatorOfAnotherProgramGetsNoPhone() throws Exception {
		assertNoPhone(coordinatorB, mentee);
		assertNoPhone(coordinatorB, mentor);
	}

	@Test
	void aMentorNeverGetsThePhoneOfTheirMenteeOrOfAnotherMentor() throws Exception {
		AppUser theirMentor = mentorIn(programA, "Diğer Mentor");
		request(mentee, theirMentor);

		assertNoPhone(theirMentor, mentee);
		assertNoPhone(theirMentor, mentor);
	}

	@Test
	void aTeammateOrTheMentorsMenteeGetsNoPhone() throws Exception {
		AppUser teammate = member("Takım Arkadaşı", startupA);
		request(mentee, mentor);

		// The teammate may open both accounts, so this also proves a 200 answer leaves the number out.
		read(PROFILE, teammate, mentee).andExpect(status().isOk());
		read(PROFILE, teammate, mentor).andExpect(status().isOk());
		assertNoPhone(teammate, mentee);
		assertNoPhone(teammate, mentor);
	}

	@Test
	void aMenteeOfAnotherTeamGetsNoPhone() throws Exception {
		AppUser stranger = member("Başka Girişimci", startupIn(programA, "Girişim C"));

		assertNoPhone(stranger, mentee);
		assertNoPhone(stranger, mentor);
	}

	@Test
	void aMentorWhoAlsoCoordinatesGetsThePhoneOnlyInTheProgramTheyRun() throws Exception {
		AppUser both = mentorIn(programA, "Mentor ve Koordinatör");
		both.grant(UserRole.COORDINATOR, PermissionSource.ADMIN, Instant.now());
		userRepository.saveAndFlush(both);
		Program ownProgram = program("Kendi Programı", both);
		AppUser ownMentee = withPhone(member("Kendi Girişimcisi", startupIn(ownProgram, "Girişim D")));
		request(mentee, both);

		read(SUMMARY, both, ownMentee).andExpect(status().isOk()).andExpect(jsonPath("$.phone").value(PHONE));
		assertNoPhone(both, mentee);
		assertNoPhone(both, mentor);
	}

	@Test
	void thePersonStillReadsAndChangesTheirOwnPhone() throws Exception {
		read(PROFILE, mentee, mentee).andExpect(status().isOk()).andExpect(jsonPath("$.phone").value(PHONE));

		mockMvc.perform(put(PROFILE, mentee.getId()).with(authentication(signedIn(mentee)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"fullName\":\"Girişimci Kişi\",\"phone\":\"+905550000107\",\"expertise\":[]}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.phone").value("+905550000107"));
	}

	// The web tells "no number" (null) from "a server that does not send numbers yet" (no key).
	@Test
	void aMissingPhoneIsSentAsNull() throws Exception {
		AppUser withoutPhone = member("Telefonsuz Kişi", startupA);

		read(SUMMARY, coordinatorA, withoutPhone).andExpect(status().isOk())
				.andExpect(jsonPath("$", hasEntry(is("phone"), nullValue())));
	}

	private void assertNoPhone(AppUser caller, AppUser person) throws Exception {
		read(SUMMARY, caller, person).andExpect(status().isNotFound());
		for (String path : PERSON_READS) {
			read(path, caller, person).andExpect(content().string(not(containsString(PHONE))));
		}
		mockMvc.perform(get("/api/mentors").with(authentication(signedIn(caller))))
				.andExpect(content().string(not(containsString(PHONE))));
		mockMvc.perform(get("/api/organizations/{id}/members", startupA.getId())
				.with(authentication(signedIn(caller))))
				.andExpect(content().string(not(containsString(PHONE))));
	}

	private ResultActions read(String path, AppUser caller, AppUser person) throws Exception {
		return mockMvc.perform(get(path, person.getId()).with(authentication(signedIn(caller))));
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@person-phone.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private AppUser withPhone(AppUser user) {
		user.setPhone(PHONE);
		return userRepository.saveAndFlush(user);
	}

	private AppUser member(String name, Organization startup) {
		AppUser member = user(name, UserRole.MENTEE);
		member.setOrganization(startup);
		return userRepository.saveAndFlush(member);
	}

	private AppUser mentorIn(Program program, String name) {
		AppUser saved = user(name, UserRole.MENTOR);
		mentorProfileRepository.saveAndFlush(MentorProfile.blankFor(saved, 1));
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(saved.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.MENTOR);
		membership.setCreatedAt(Instant.now());
		membership.setDecidedAt(Instant.now());
		programMentorRepository.saveAndFlush(membership);
		return saved;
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

	private void request(AppUser requester, AppUser requested) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(requester);
		request.setMentor(requested);
		request.setOrganization(startupA);
		request.setRequestedForName(startupA.getName());
		request.setSupportArea("Pazar");
		request.setSummary("Pazar araştırması");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		mentorshipRequestRepository.saveAndFlush(request);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "person-phone-test-uid"), null,
				List.of());
	}
}
