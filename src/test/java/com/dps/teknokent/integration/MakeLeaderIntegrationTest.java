package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.TeamChangeKind;
import com.dps.teknokent.domain.TeamChangeStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramCoordinator;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.entity.TeamChangeRequest;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.repository.TeamChangeRequestRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/** "Takım lideri yap": the leader asks, the coordinator decides, and what happens when things change meanwhile. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MakeLeaderIntegrationTest {

	private static final String MAKE_LEADER = "/api/organizations/{organizationId}/members/{memberId}/leader";
	private static final String DECIDE = "/api/coordinator/programs/{programId}/approvals/team-changes/{requestId}";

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
	private TeamChangeRequestRepository teamChangeRequestRepository;
	@Autowired
	private NotificationRepository notificationRepository;

	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private Program program;
	private Organization team;
	private AppUser founder;
	private AppUser member;

	@BeforeEach
	void setUp() {
		admin = user("Admin Test", UserRole.ADMIN, null);
		coordinator = user("Koordinatör Bir", UserRole.COORDINATOR, null);
		otherCoordinator = user("Koordinatör İki", UserRole.COORDINATOR, null);
		program = program("METUStars Explore", coordinator);
		program("Kuluçka 2026", otherCoordinator);
		team = team("Yıldız Team", program);
		founder = user("Merve Geçer", UserRole.MENTEE, team);
		member = user("Zeynep Beyza Takkabulan", UserRole.MENTEE, team);
		team.setFounder(founder);
		team = organizationRepository.saveAndFlush(team);
	}

	@Test
	void waitsForTheCoordinatorAndChangesNothingBefore() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk())
				.andExpect(jsonPath("$.waitingForApproval").value(true));

		TeamChangeRequest request = onlyRequest();
		assertThat(request.getKind()).isEqualTo(TeamChangeKind.LEADER);
		assertThat(request.getStatus()).isEqualTo(TeamChangeStatus.PENDING);
		assertThat(request.getProgramId()).isEqualTo(program.getId());
		assertLeader(founder);
		assertThat(notifications(member)).singleElement()
				.satisfies(told -> assertThat(told.getBody()).contains("Merve Geçer", "Yıldız Team"));
		assertThat(notifications(coordinator)).singleElement().satisfies(told -> assertThat(told.getHref())
				.isEqualTo("/coordinator/programs/" + program.getId() + "/approvals"));
		mockMvc.perform(get("/api/organizations/{id}/team-changes", team.getId())
				.with(authentication(signedIn(member))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].kind").value("LEADER"));
	}

	@Test
	void approvalHandsOverTheLeadAndBothStayInTheTeam() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		decide(coordinator, true).andExpect(status().isOk()).andExpect(jsonPath("$.teamChanges").isEmpty());

		assertLeader(member);
		assertInTeam(founder);
		assertInTeam(member);
		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.APPROVED);
		assertThat(onlyRequest().getDecidedBy().getId()).isEqualTo(coordinator.getId());
		assertThat(notifications(founder)).singleElement()
				.satisfies(told -> assertThat(told.getTitle()).isEqualTo("Takım lideri değişti"));
		assertThat(notifications(member)).extracting(Notification::getTitle)
				.containsExactlyInAnyOrder("Takım lideri olman istendi", "Artık takım liderisin");
	}

	@Test
	void rejectionKeepsTheLeaderAndTellsBoth() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		decide(coordinator, false).andExpect(status().isOk());

		assertLeader(founder);
		assertInTeam(member);
		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.REJECTED);
		assertThat(notifications(founder)).hasSize(1);
		assertThat(notifications(member)).hasSize(2);
	}

	@Test
	void onlyTheLeaderMayAsk() throws Exception {
		AppUser third = user("Ayşe Çelik", UserRole.MENTEE, team);
		AppUser outsider = user("Ece Kurt", UserRole.MENTEE, team("Pazar Lab", program));

		makeLeader(member, third).andExpect(status().isBadRequest());
		makeLeader(member, member).andExpect(status().isBadRequest());
		makeLeader(outsider, member).andExpect(status().isNotFound());
		makeLeader(coordinator, member).andExpect(status().isNotFound());

		assertThat(teamChangeRequestRepository.findAll()).isEmpty();
		assertLeader(founder);
	}

	@Test
	void onlyAnApprovedTeamMemberOtherThanTheLeaderCanBeChosen() throws Exception {
		AppUser pending = user("Bekleyen Üye", UserRole.MENTEE, team);
		pending.setStatus(UserAccountStatus.PENDING);
		userRepository.saveAndFlush(pending);
		AppUser outsider = user("Ece Kurt", UserRole.MENTEE, team("Pazar Lab", program));

		makeLeader(founder, pending).andExpect(status().isBadRequest());
		makeLeader(founder, founder).andExpect(status().isBadRequest());
		makeLeader(founder, outsider).andExpect(status().isNotFound());

		assertThat(teamChangeRequestRepository.findAll()).isEmpty();
	}

	@Test
	void oneLeaderRequestWaitsAtATimeAndTheLeaderCanWithdrawIt() throws Exception {
		AppUser third = user("Ayşe Çelik", UserRole.MENTEE, team);
		makeLeader(founder, member).andExpect(status().isOk());
		makeLeader(founder, third).andExpect(status().isBadRequest());
		makeLeader(founder, member).andExpect(status().isBadRequest());
		UUID requestId = onlyRequest().getId();

		cancel(member, requestId).andExpect(status().isNotFound());
		cancel(founder, requestId).andExpect(status().isOk());

		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.CANCELLED);
		decideRequest(coordinator, requestId, true).andExpect(status().isBadRequest());
		assertLeader(founder);
		makeLeader(founder, third).andExpect(status().isOk());
	}

	@Test
	void someoneWaitingToLeaveCannotBeChosen() throws Exception {
		requestLeave(member).andExpect(status().isCreated());

		makeLeader(founder, member).andExpect(status().isBadRequest());
	}

	@Test
	void theChosenPersonMayStillAskToLeaveWhichClosesTheLeaderRequest() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		requestLeave(member).andExpect(status().isCreated());

		assertThat(teamChangeRequestRepository.findByOrganizationIdAndStatusOrderByCreatedAtAsc(team.getId(),
				TeamChangeStatus.PENDING)).singleElement()
				.satisfies(waiting -> assertThat(waiting.getKind()).isEqualTo(TeamChangeKind.LEAVE));
		assertThat(notifications(founder)).singleElement()
				.satisfies(told -> assertThat(told.getBody()).contains("Zeynep Beyza Takkabulan", "Yıldız Team"));
	}

	@Test
	void approvalClosesTheRequestWhenTheChosenPersonLostTheirApproval() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());
		member.setStatus(UserAccountStatus.REJECTED);
		userRepository.saveAndFlush(member);

		decide(coordinator, true).andExpect(status().isOk()).andExpect(jsonPath("$.teamChanges").isEmpty());

		assertClosedWithoutAChange();
	}

	@Test
	void approvalClosesTheRequestWhenTheChosenPersonIsNoLongerInTheTeam() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());
		member.setOrganization(null);
		userRepository.saveAndFlush(member);

		decide(coordinator, true).andExpect(status().isOk());

		assertClosedWithoutAChange();
	}

	@Test
	void approvalClosesTheRequestOfAnArchivedStartup() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());
		team.setArchivedAt(Instant.now());
		organizationRepository.saveAndFlush(team);

		decide(coordinator, true).andExpect(status().isOk());

		assertClosedWithoutAChange();
	}

	@Test
	void staffMayStillChangeTheFounderWhichClosesTheRequest() throws Exception {
		AppUser third = user("Ayşe Çelik", UserRole.MENTEE, team);
		makeLeader(founder, member).andExpect(status().isOk());

		changeFounder(third).andExpect(status().isOk());

		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.CANCELLED);
		assertLeader(third);
	}

	@Test
	void staffMayMakeTheChosenPersonFounderWithoutWaiting() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		changeFounder(member).andExpect(status().isOk());

		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.CANCELLED);
		assertLeader(member);
	}

	@Test
	void theLeaderMayStillLeaveAndNameTheChosenPerson() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		mockMvc.perform(post("/api/organizations/{id}/leave", team.getId())
				.with(authentication(signedIn(founder)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"successorId\":\"" + member.getId() + "\"}"))
				.andExpect(status().isOk());

		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.CANCELLED);
		assertLeader(member);
	}

	@Test
	void aStartupOutsideAnyProgramChangesItsLeaderAtOnce() throws Exception {
		programStartupRepository.deleteAll(
				programStartupRepository.findByOrganizationIdOrderByCreatedAtAsc(team.getId()));
		programStartupRepository.flush();

		makeLeader(founder, member).andExpect(status().isOk())
				.andExpect(jsonPath("$.waitingForApproval").value(false));

		assertLeader(member);
		assertInTeam(founder);
		assertThat(teamChangeRequestRepository.findAll()).isEmpty();
		assertThat(notifications(member)).hasSize(1);
		assertThat(notifications(founder)).isEmpty();
	}

	@Test
	void aCoordinatorOfAnotherProgramCannotDecide() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		decide(otherCoordinator, true).andExpect(status().isBadRequest());

		assertLeader(founder);
		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.PENDING);
	}

	@Test
	void theChosenPersonCannotBeRemovedWhileTheLeaderRequestWaits() throws Exception {
		makeLeader(founder, member).andExpect(status().isOk());

		mockMvc.perform(post("/api/organizations/{id}/members/{memberId}/removal-request", team.getId(),
				member.getId()).with(authentication(signedIn(founder))))
				.andExpect(status().isBadRequest());

		assertThat(onlyRequest().getKind()).isEqualTo(TeamChangeKind.LEADER);
	}

	private void assertClosedWithoutAChange() {
		assertThat(onlyRequest().getStatus()).isEqualTo(TeamChangeStatus.CANCELLED);
		assertLeader(founder);
		assertThat(notifications(founder)).hasSize(1);
		assertThat(notifications(coordinator)).hasSize(2);
	}

	private void assertLeader(AppUser leader) {
		assertThat(organizationRepository.findById(team.getId()).orElseThrow().getFounder().getId())
				.isEqualTo(leader.getId());
	}

	private void assertInTeam(AppUser person) {
		assertThat(userRepository.findOrganizationIdById(person.getId())).contains(team.getId());
	}

	private TeamChangeRequest onlyRequest() {
		List<TeamChangeRequest> requests = teamChangeRequestRepository.findAll();
		assertThat(requests).hasSize(1);
		return requests.get(0);
	}

	private ResultActions makeLeader(AppUser actor, AppUser chosen) throws Exception {
		return mockMvc.perform(post(MAKE_LEADER, team.getId(), chosen.getId()).with(authentication(signedIn(actor))));
	}

	private ResultActions requestLeave(AppUser actor) throws Exception {
		return mockMvc.perform(post("/api/organizations/{id}/leave-request", team.getId())
				.with(authentication(signedIn(actor))));
	}

	private ResultActions cancel(AppUser actor, UUID requestId) throws Exception {
		return mockMvc.perform(post("/api/organizations/{id}/team-changes/{requestId}/cancel", team.getId(), requestId)
				.with(authentication(signedIn(actor))));
	}

	private ResultActions decide(AppUser actor, boolean accepted) throws Exception {
		return decideRequest(actor, onlyRequest().getId(), accepted);
	}

	private ResultActions decideRequest(AppUser actor, UUID requestId, boolean accepted) throws Exception {
		return mockMvc.perform(post(DECIDE, program.getId(), requestId)
				.with(authentication(signedIn(actor)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"accepted\":" + accepted + "}"));
	}

	private ResultActions changeFounder(AppUser newFounder) throws Exception {
		return mockMvc.perform(post("/api/organizations/{id}/founder", team.getId())
				.with(authentication(signedIn(admin)))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"newFounderId\":\"" + newFounder.getId() + "\"}"));
	}

	private List<Notification> notifications(AppUser recipient) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(recipient.getId());
	}

	private AppUser user(String name, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@make-leader.test");
		user.setRole(role);
		user.setOrganization(organization);
		return userRepository.saveAndFlush(user);
	}

	private Organization team(String name, Program joined) {
		Organization organization = new Organization();
		organization.setName(name);
		Organization saved = organizationRepository.saveAndFlush(organization);
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(joined.getId());
		startup.setOrganizationId(saved.getId());
		startup.setCreatedAt(Instant.now());
		programStartupRepository.saveAndFlush(startup);
		return saved;
	}

	private Program program(String name, AppUser runBy) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		Program saved = programRepository.saveAndFlush(created);
		runs(saved, runBy);
		return saved;
	}

	private void runs(Program coordinated, AppUser runBy) {
		ProgramCoordinator link = new ProgramCoordinator();
		link.setId(UUID.randomUUID());
		link.setProgramId(coordinated.getId());
		link.setUserId(runBy.getId());
		link.setAddedBy(admin.getId());
		link.setCreatedAt(Instant.now());
		programCoordinatorRepository.saveAndFlush(link);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "make-leader-uid"), null,
				List.of());
	}
}
