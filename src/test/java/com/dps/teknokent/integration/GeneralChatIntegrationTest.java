package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.MentorshipRequestClosureService;

import jakarta.persistence.EntityManager;

/**
 * The one chat of a mentor and the founder who wrote to them: who reads it, who writes in it and until when, what
 * answers the mentor's question, and whose chat a meeting planned from it joins.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class GeneralChatIntegrationTest {

	private static final String REQUESTS = "/api/mentorship-requests";
	private static final String REQUEST = REQUESTS + "/{id}";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private MeetingRepository meetingRepository;

	@Autowired
	private MentorshipRequestClosureService closureService;

	private AppUser mentor;
	private AppUser founder;
	private AppUser teammate;
	private AppUser admin;
	private Organization team;

	@BeforeEach
	void setUp() {
		team = new Organization();
		team.setName("Team One");
		team = organizationRepository.saveAndFlush(team);
		mentor = user("Deniz Yılmaz", UserRole.MENTOR, null);
		founder = user("Ece Kaya", UserRole.MENTEE, team);
		teammate = user("Can Demir", UserRole.MENTEE, team);
		admin = user("Sena Koray", UserRole.ADMIN, null);
	}

	@Test
	void aTeammateSeesTheRequestButNotTheChat() throws Exception {
		MentorshipRequest request = request(founder, MentorshipRequestStatus.ACCEPTED);
		write(mentor, request, "Merhaba").andExpect(status().isOk());

		for (AppUser reader : List.of(mentor, founder, admin)) {
			read(reader, request).andExpect(jsonPath("$.messages.length()").value(1));
		}
		list(founder).andExpect(jsonPath("$[0].messages.length()").value(1));
		read(teammate, request).andExpect(jsonPath("$.status").value("ACCEPTED"))
				.andExpect(jsonPath("$.messages.length()").value(0));
		list(teammate).andExpect(jsonPath("$[0].status").value("ACCEPTED"))
				.andExpect(jsonPath("$[0].messages.length()").value(0));
		mockMvc.perform(post(REQUEST + "/read", request.getId()).with(authentication(signedIn(teammate))))
				.andExpect(status().isBadRequest());
	}

	@Test
	void onlyAnAnswerSettlesTheMentorsQuestion() throws Exception {
		MentorshipRequest request = request(founder, MentorshipRequestStatus.MORE_INFO_REQUESTED);

		reply(request, "\"answersQuestion\": false").andExpect(jsonPath("$.status").value("MORE_INFO_REQUESTED"))
				.andExpect(jsonPath("$.messages[0].messageType").value("MENTEE_MESSAGE"));
		reply(request, "\"answersQuestion\": true").andExpect(jsonPath("$.status").value("PENDING"))
				.andExpect(jsonPath("$.messages[1].messageType").value("MENTEE_REPLY"));
	}

	@Test
	void aClientThatDoesNotSayStillAnswersWithAnyMessage() throws Exception {
		MentorshipRequest request = request(founder, MentorshipRequestStatus.MORE_INFO_REQUESTED);

		reply(request, "\"documentId\": null").andExpect(jsonPath("$.status").value("PENDING"));
	}

	@Test
	void aChatStaysOpenAfterTheEndOnlyWhenTheTwoWorkedTogether() throws Exception {
		MentorshipRequest worked = request(founder, MentorshipRequestStatus.WITHDRAWN);
		worked.setAcceptedAt(Instant.now().minus(Duration.ofDays(5)));
		requestRepository.saveAndFlush(worked);
		MentorshipRequest refused = request(founder, MentorshipRequestStatus.DECLINED);

		write(mentor, worked, "Nasıl gidiyor?").andExpect(status().isOk())
				.andExpect(jsonPath("$.takesMessages").value(true))
				.andExpect(jsonPath("$.acceptedAt").isNotEmpty());
		reply(worked, "\"answersQuestion\": false").andExpect(jsonPath("$.status").value("WITHDRAWN"));
		write(mentor, refused, "Merhaba").andExpect(status().isBadRequest());
		read(founder, refused).andExpect(jsonPath("$.takesMessages").value(false));

		founder.setStatus(UserAccountStatus.DELETED);
		userRepository.saveAndFlush(founder);
		write(mentor, worked, "Orada mısın?").andExpect(status().isBadRequest());
	}

	@Test
	void readingAndWritingLeaveTheDayTheRequestWasClosed() throws Exception {
		MentorshipRequest ended = request(founder, MentorshipRequestStatus.WITHDRAWN);
		ended.setAcceptedAt(Instant.now().minus(Duration.ofDays(5)));
		requestRepository.saveAndFlush(ended);
		entityManager.clear();
		Instant closedAt = requestRepository.findById(ended.getId()).orElseThrow().getUpdatedAt();

		write(mentor, ended, "Selam").andExpect(jsonPath("$.mentorReadAt").isNotEmpty());
		mockMvc.perform(post(REQUEST + "/read", ended.getId()).with(authentication(signedIn(founder))))
				.andExpect(status().isOk());
		entityManager.flush();
		entityManager.clear();

		MentorshipRequest reloaded = requestRepository.findById(ended.getId()).orElseThrow();
		assertThat(reloaded.getUpdatedAt()).isEqualTo(closedAt);
		assertThat(reloaded.getMentorReadAt()).isNotNull();
		assertThat(reloaded.getMenteeReadAt()).isNotNull();
	}

	@Test
	void aMeetingPlannedFromAChatJoinsThatPersonsRequest() throws Exception {
		MentorshipRequest foundersRequest = request(founder, MentorshipRequestStatus.ACCEPTED);
		request(teammate, MentorshipRequestStatus.ACCEPTED);

		plan(foundersRequest, 1);
		plan(foundersRequest, 2);

		assertThat(meetingRepository.findAll().stream()
				.filter(meeting -> meeting.getMentor() != null && meeting.getMentor().getId().equals(mentor.getId())))
				.hasSize(2)
				.allSatisfy(meeting -> assertThat(meeting.getMentorshipRequest().getRequester().getId())
						.isEqualTo(founder.getId()));
	}

	@Test
	void aTeammateDoesNotReadTheMentorsQuestionButSeesProposedTimes() throws Exception {
		MentorshipRequest asked = request(founder, MentorshipRequestStatus.MORE_INFO_REQUESTED);
		asked.setMentorMessage("Kaç kullanıcınız var?");
		requestRepository.saveAndFlush(asked);

		read(founder, asked).andExpect(jsonPath("$.mentorMessage").value("Kaç kullanıcınız var?"));
		read(teammate, asked).andExpect(jsonPath("$.mentorMessage").doesNotExist());
		list(teammate).andExpect(jsonPath("$[0].mentorMessage").doesNotExist());

		asked.recordDecision(MentorshipRequestStatus.COUNTER_PROPOSED, "proposedSlots:2030-01-10T10:00");
		requestRepository.saveAndFlush(asked);
		list(teammate).andExpect(jsonPath("$[0].mentorMessage").value("proposedSlots:2030-01-10T10:00"));
	}

	@Test
	void planningFromAChatAcceptsThatPersonsWaitingRequest() throws Exception {
		MentorshipRequest foundersRequest = request(founder, MentorshipRequestStatus.PENDING);
		MentorshipRequest teammatesRequest = request(teammate, MentorshipRequestStatus.PENDING);

		plan(foundersRequest, 1);

		assertThat(foundersRequest.getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(teammatesRequest.getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
	}

	@Test
	void aMentorCannotOpenARefusedChatAgainByPlanningAMeeting() throws Exception {
		MentorshipRequest refused = request(founder, MentorshipRequestStatus.DECLINED);

		mockMvc.perform(planning(refused, 1)).andExpect(status().isForbidden());

		assertThat(requestRepository.findAll().stream()
				.filter(item -> item.getMentor().getId().equals(mentor.getId())))
				.singleElement().extracting(MentorshipRequest::getStatus).isEqualTo(MentorshipRequestStatus.DECLINED);
	}

	@Test
	void aCancelledMeetingNobodyAskedForDoesNotLeaveTheChatOpen() throws Exception {
		MentorshipRequest accepted = request(founder, MentorshipRequestStatus.ACCEPTED);
		plan(accepted, 1);
		plan(accepted, 2);
		MentorshipRequest made = requestRepository.findAll().stream()
				.filter(item -> item.getMentor().getId().equals(mentor.getId())
						&& item.isMadeForCalendarMeeting())
				.findFirst().orElseThrow();
		assertThat(made.takesMessages()).isTrue();

		closureService.closeUnusedCalendarRequests(
				List.of(meetingRepository.findLiveByMentorshipRequestId(made.getId()).orElseThrow().getId()));
		entityManager.flush();

		assertThat(made.getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
		assertThat(made.takesMessages()).isFalse();
		// Not a question: a teammate still sees that the calendar made this request.
		read(teammate, made).andExpect(jsonPath("$.mentorMessage").value(MentorshipRequest.FROM_CALENDAR));
	}

	@Test
	void theChatTellsWhetherTheRequesterIsStillOnTheStartup() throws Exception {
		MentorshipRequest request = request(founder, MentorshipRequestStatus.ACCEPTED);
		read(mentor, request).andExpect(jsonPath("$.requesterOnTeam").value(true));

		founder.setOrganization(null);
		userRepository.saveAndFlush(founder);

		read(mentor, request).andExpect(jsonPath("$.requesterOnTeam").value(false))
				.andExpect(jsonPath("$.takesMessages").value(true));
	}

	private void plan(MentorshipRequest request, int inDays) throws Exception {
		mockMvc.perform(planning(request, inDays)).andExpect(status().is2xxSuccessful());
	}

	private MockHttpServletRequestBuilder planning(MentorshipRequest request, int inDays) {
		String body = """
				{"scheduledAt": "%s", "durationMinutes": 30, "agenda": "Pazar",
				 "recipients": [{"mentorshipRequestId": "%s"}]}
				""".formatted(Instant.now().plus(Duration.ofDays(inDays)), request.getId());
		return post("/api/meetings/batch").with(authentication(signedIn(mentor)))
				.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private ResultActions write(AppUser author, MentorshipRequest request, String text) throws Exception {
		return mockMvc.perform(post(REQUEST + "/mentor-messages", request.getId())
				.with(authentication(signedIn(author)))
				.contentType(MediaType.APPLICATION_JSON).content("{\"message\": \"" + text + "\"}"));
	}

	private ResultActions reply(MentorshipRequest request, String field) throws Exception {
		return mockMvc.perform(post(REQUEST + "/messages", request.getId()).with(authentication(signedIn(founder)))
				.contentType(MediaType.APPLICATION_JSON).content("{\"message\": \"Tamam\", " + field + "}"))
				.andExpect(status().isOk());
	}

	private ResultActions read(AppUser reader, MentorshipRequest request) throws Exception {
		return mockMvc.perform(get(REQUEST, request.getId()).with(authentication(signedIn(reader))))
				.andExpect(status().isOk());
	}

	private ResultActions list(AppUser reader) throws Exception {
		return mockMvc.perform(get(REQUESTS).param("organizationId", team.getId().toString())
				.with(authentication(signedIn(reader)))).andExpect(status().isOk());
	}

	private MentorshipRequest request(AppUser requester, MentorshipRequestStatus status) {
		MentorshipRequest created = new MentorshipRequest();
		created.setRequester(requester);
		created.setMentor(mentor);
		created.setOrganization(team);
		created.setRequestedForName(team.getName());
		created.setSupportArea("Pazar");
		created.setSummary("Pazar araştırması");
		created.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		created.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		created.setMeetingMode(MeetingMode.ONLINE);
		created.setStatus(status);
		return requestRepository.saveAndFlush(created);
	}

	private AppUser user(String name, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@general-chat.test");
		user.setRole(role);
		user.setOrganization(organization);
		return userRepository.saveAndFlush(user);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "general-chat-test-uid"), null,
				List.of());
	}
}
