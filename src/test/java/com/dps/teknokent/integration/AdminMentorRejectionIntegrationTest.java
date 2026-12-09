package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * An admin rejecting a mentor's account at /admin closes the program applications and invitations nobody answered,
 * so no coordinator can still accept a mentor whose account was turned down. The test runs in one transaction, so
 * the row lock that keeps the admin's and a coordinator's decisions apart is never contested here.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminMentorRejectionIntegrationTest {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private ProgramRepository programRepository;
	@Autowired
	private ProgramCoordinatorRepository programCoordinatorRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;

	private AppUser admin;
	private AppUser coordinator;
	private AppUser applicant;
	private AppUser otherApplicant;
	private Program incubation;
	private Program preIncubation;

	@BeforeEach
	void setUp() {
		admin = user("Yönetici", UserRole.ADMIN, UserAccountStatus.APPROVED);
		coordinator = user("Koordinatör", UserRole.COORDINATOR, UserAccountStatus.APPROVED);
		applicant = user("Başvuran Mentor", UserRole.MENTOR, UserAccountStatus.PENDING);
		otherApplicant = user("Diğer Mentor", UserRole.MENTOR, UserAccountStatus.PENDING);
		incubation = program("Kuluçka 2026");
		preIncubation = program("Ön Kuluçka 2026");
		membership(incubation, applicant, ProgramMentorInvitedBy.MENTOR);
		membership(preIncubation, applicant, ProgramMentorInvitedBy.COORDINATOR);
		membership(incubation, otherApplicant, ProgramMentorInvitedBy.MENTOR);
	}

	@Test
	void rejectingAMentorsAccountDeclinesTheirOpenProgramApplicationsAndEmptiesTheQueue() throws Exception {
		mockMvc.perform(get("/api/coordinator/programs/{id}/approvals", incubation.getId())
				.with(authentication(signedIn(coordinator))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mentors.length()").value(2));

		mockMvc.perform(patch("/api/users/{id}/status", applicant.getId())
				.with(authentication(signedIn(admin)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"REJECTED\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.user.status").value("REJECTED"));

		assertThat(programMentorRepository.findByMentorIdOrderByCreatedAtAsc(applicant.getId()))
				.hasSize(2)
				.allSatisfy(closed -> {
					assertThat(closed.getStatus()).isEqualTo(ProgramMentorStatus.REJECTED);
					assertThat(closed.getDecidedAt()).isNotNull();
				});
		assertThat(programMentorRepository.findByMentorIdOrderByCreatedAtAsc(otherApplicant.getId()))
				.singleElement()
				.satisfies(open -> assertThat(open.getStatus()).isEqualTo(ProgramMentorStatus.PENDING));
		mockMvc.perform(get("/api/coordinator/programs/{id}/approvals", incubation.getId())
				.with(authentication(signedIn(coordinator))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mentors.length()").value(1))
				.andExpect(jsonPath("$.mentors[0].id").value(otherApplicant.getId().toString()));
		mockMvc.perform(post("/api/coordinator/programs/{id}/approvals/mentors/{m}", incubation.getId(),
				applicant.getId())
				.with(authentication(signedIn(coordinator)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"accepted\":true}"))
				.andExpect(status().is4xxClientError());
		assertThat(programMentorRepository.findByProgramIdAndMentorId(incubation.getId(), applicant.getId()))
				.hasValueSatisfying(closed -> assertThat(closed.getStatus()).isEqualTo(ProgramMentorStatus.REJECTED));
	}

	@Test
	void approvingAMentorsAccountLeavesTheirProgramApplicationsToTheCoordinators() throws Exception {
		mockMvc.perform(patch("/api/users/{id}/status", applicant.getId())
				.with(authentication(signedIn(admin)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"APPROVED\"}"))
				.andExpect(status().isOk());

		assertThat(programMentorRepository.findByMentorIdOrderByCreatedAtAsc(applicant.getId()))
				.hasSize(2)
				.allSatisfy(open -> assertThat(open.getStatus()).isEqualTo(ProgramMentorStatus.PENDING));
	}

	private AppUser user(String name, UserRole role, UserAccountStatus accountStatus) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@rejection.test");
		user.setRole(role);
		user.setStatus(accountStatus);
		return userRepository.saveAndFlush(user);
	}

	private Program program(String name) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		created.setStartDate(LocalDate.of(2026, 9, 1));
		created.setEndDate(LocalDate.of(2027, 1, 31));
		created = programRepository.saveAndFlush(created);
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(created.getId());
		link.setUserId(coordinator.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
		return created;
	}

	private void membership(Program program, AppUser mentor, ProgramMentorInvitedBy invitedBy) {
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(mentor.getId());
		membership.setStatus(ProgramMentorStatus.PENDING);
		membership.setInvitedBy(invitedBy);
		membership.setCreatedAt(Instant.now());
		programMentorRepository.saveAndFlush(membership);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "rejection-test-uid"), null,
				List.of());
	}
}
