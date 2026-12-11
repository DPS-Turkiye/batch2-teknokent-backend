package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.MailService;

/**
 * A coordinator's match through the real endpoint, services and database, with match mails switched on: who is
 * written to and who is notified. Only the mail provider is replaced.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.mail.match-proposal.enabled=true")
class ProgramMatchingMailIntegrationTest {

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
	private ProgramStartupRepository programStartupRepository;
	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private MentorshipRepository mentorshipRepository;
	@Autowired
	private NotificationRepository notificationRepository;

	@MockitoBean
	private MailService mailService;

	private AppUser coordinator;
	private Program program;
	private Organization team;
	private AppUser mentor;
	private AppUser founder;
	private AppUser member;
	private AppUser unapproved;
	private AppUser advisor;

	@BeforeEach
	void setUp() {
		when(mailService.link(anyString())).thenAnswer(invocation -> "https://menton.test" + invocation.getArgument(0));
		AppUser admin = user("Yönetici", "admin@match.test", UserRole.ADMIN);
		coordinator = user("Koordinatör", "koordinator@match.test", UserRole.COORDINATOR);
		program = program(admin);
		Organization organization = new Organization();
		organization.setName("Terra");
		team = organizationRepository.saveAndFlush(organization);
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(program.getId());
		startup.setOrganizationId(team.getId());
		startup.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(startup);

		// A mentor from the pool who is also one of the team's mentees.
		mentor = user("Nihan Öztürk", "nihan@match.test", UserRole.MENTOR);
		mentor.grant(UserRole.MENTEE, PermissionSource.ADMIN, Instant.now());
		mentor = onTeam(mentor);
		founder = onTeam(user("Mert Aydın", "mert@match.test", UserRole.MENTEE));
		member = onTeam(user("Can Er", "can@match.test", UserRole.MENTEE));
		unapproved = user("Ece Kaya", "ece@match.test", UserRole.MENTEE);
		unapproved.setStatus(UserAccountStatus.PENDING);
		unapproved = onTeam(unapproved);
		advisor = onTeam(user("Selin Aksoy", "selin@match.test", UserRole.ACADEMICIAN));

		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(mentor.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		membership.setCreatedAt(Instant.now());
		programMentorRepository.saveAndFlush(membership);
	}

	@Test
	void aMatchMailsTheMentorAndTheApprovedMenteesOnceAndTellsTheMentorOnlyAboutTheTeam() throws Exception {
		mockMvc.perform(post("/api/coordinator/programs/{id}/matching", program.getId())
				.with(authentication(signedIn(coordinator)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"organizationId\":\"" + team.getId() + "\",\"mentorId\":\"" + mentor.getId() + "\"}"))
				.andExpect(status().isOk());

		assertThat(mentorshipRepository.findByOrganizationIdIn(List.of(team.getId())))
				.extracting(Mentorship::getStatus)
				.containsExactly(MentorshipStatus.ACTIVE);
		ArgumentCaptor<String> addresses = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> subjects = ArgumentCaptor.forClass(String.class);
		verify(mailService, atLeastOnce()).sendAfterCommit(addresses.capture(), subjects.capture(), anyString(),
				any(), any(), any());
		List<String> mails = IntStream.range(0, addresses.getAllValues().size())
				.mapToObj(i -> addresses.getAllValues().get(i) + " → " + subjects.getAllValues().get(i))
				.toList();
		assertThat(mails).containsExactlyInAnyOrder(
				"nihan@match.test → menton: yeni mentorluk eşleşmesi",
				"mert@match.test → menton: mentorunuz belirlendi",
				"can@match.test → menton: mentorunuz belirlendi");
		assertThat(titlesFor(mentor)).containsExactly("Yeni mentorluk eşleşmesi");
		for (AppUser mentee : List.of(founder, member, unapproved)) {
			assertThat(titlesFor(mentee)).containsExactly("Mentorunuz belirlendi");
		}
		assertThat(titlesFor(advisor)).isEmpty();
	}

	private List<String> titlesFor(AppUser reader) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(reader.getId()).stream()
				.map(Notification::getTitle)
				.toList();
	}

	private AppUser onTeam(AppUser user) {
		user.setOrganization(team);
		user.setProgramId(program.getId());
		return userRepository.saveAndFlush(user);
	}

	private AppUser user(String name, String email, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(email);
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		return userRepository.saveAndFlush(user);
	}

	private Program program(AppUser admin) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName("METU Stars 2026");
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

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "matching-test-uid"), null,
				List.of());
	}
}
