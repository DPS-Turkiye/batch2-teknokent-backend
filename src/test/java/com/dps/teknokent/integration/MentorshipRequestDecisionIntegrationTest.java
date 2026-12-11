package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.security.AppUserPrincipal;

/**
 * A mentor's answer to a request over HTTP: an accepted request that never got a meeting can be closed by its own
 * mentor with a reason, and an accept books the meeting at the mentor's own length.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MentorshipRequestDecisionIntegrationTest {

	private static final String DECISION = "/api/mentorship-requests/{id}/decision";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private MentorProfileRepository mentorProfileRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Autowired
	private MeetingRepository meetingRepository;

	private AppUser mentor;
	private AppUser founder;

	@BeforeEach
	void setUp() {
		mentor = mentor("Deniz Yılmaz", 30);
		founder = founderOfTeam("Ece Kaya");
	}

	@Test
	void theMentorClosesAnAcceptedRequestWithNoMeetingAndTheReasonIsKept() throws Exception {
		MentorshipRequest stuck = request(MentorshipRequestStatus.ACCEPTED, null);

		decide(mentor, stuck, mentor.getId(), MentorshipRequestStatus.DECLINED, "Düzenli mentorluğa geçtik")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("DECLINED"))
				.andExpect(jsonPath("$.rejectionReason").value("Düzenli mentorluğa geçtik"));
	}

	@Test
	void anotherMentorNamingTheRealMentorInTheBodyCannotCloseIt() throws Exception {
		MentorshipRequest stuck = request(MentorshipRequestStatus.ACCEPTED, null);
		AppUser other = mentor("Selin Aksoy", 45);

		decide(other, stuck, mentor.getId(), MentorshipRequestStatus.DECLINED, "Kapatıyorum")
				.andExpect(status().isBadRequest());

		assertThat(statusOf(stuck)).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void anAcceptedRequestWithItsOwnMeetingCannotBeClosed() throws Exception {
		MentorshipRequest booked = request(MentorshipRequestStatus.ACCEPTED, null);
		meetingRepository.saveAndFlush(meeting(booked));

		decide(mentor, booked, mentor.getId(), MentorshipRequestStatus.DECLINED, "Kapatıyorum")
				.andExpect(status().isConflict());

		assertThat(statusOf(booked)).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void anAcceptedRequestWhoseTeamMetTheMentorWithoutALinkCannotBeClosed() throws Exception {
		MentorshipRequest accepted = request(MentorshipRequestStatus.ACCEPTED, null);
		Meeting unlinked = meeting(accepted);
		unlinked.setMentorshipRequest(null);
		meetingRepository.saveAndFlush(unlinked);

		decide(mentor, accepted, mentor.getId(), MentorshipRequestStatus.DECLINED, "Kapatıyorum")
				.andExpect(status().isConflict());

		assertThat(statusOf(accepted)).isEqualTo(MentorshipRequestStatus.ACCEPTED);
	}

	@Test
	void acceptingBooksTheMeetingAtTheMentorsOwnLength() throws Exception {
		MentorshipRequest pending = request(MentorshipRequestStatus.PENDING, "preferredSlots:2099-03-04T11:00");

		decide(mentor, pending, mentor.getId(), MentorshipRequestStatus.ACCEPTED, "Görüşme saati: 2099-03-04T11:00")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("ACCEPTED"));

		assertThat(meetingRepository.findLiveByMentorshipRequestId(pending.getId()))
				.hasValueSatisfying(meeting -> assertThat(meeting.getDurationMinutes()).isEqualTo(30));
	}

	private ResultActions decide(AppUser caller, MentorshipRequest request, UUID bodyMentorId,
			MentorshipRequestStatus decision, String message) throws Exception {
		String body = """
				{"mentorId": "%s", "status": "%s", "message": "%s"}
				""".formatted(bodyMentorId, decision, message);
		return mockMvc.perform(patch(DECISION, request.getId())
				.with(authentication(signedIn(caller)))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	private MentorshipRequestStatus statusOf(MentorshipRequest request) {
		return mentorshipRequestRepository.findById(request.getId()).orElseThrow().getStatus();
	}

	private MentorshipRequest request(MentorshipRequestStatus requestStatus, String requesterMessage) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(founder);
		request.setMentor(mentor);
		request.setOrganization(founder.getOrganization());
		request.setRequestedForName(founder.getOrganization().getName());
		request.setSupportArea("Pazar");
		request.setSummary("Pazar araştırması");
		request.setRequesterMessage(requesterMessage);
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(requestStatus);
		return mentorshipRequestRepository.saveAndFlush(request);
	}

	private static Meeting meeting(MentorshipRequest request) {
		return Meeting.forLoggedEntry(request, Instant.parse("2099-02-01T09:00:00Z"), 45, "Pazar", null, null,
				MeetingStatus.SCHEDULED, null, false);
	}

	private AppUser founderOfTeam(String name) {
		AppUser saved = user(name, UserRole.MENTEE);
		Organization team = new Organization();
		team.setName("Team TNT");
		team.setFounder(saved);
		team = organizationRepository.saveAndFlush(team);
		saved.setOrganization(team);
		return userRepository.saveAndFlush(saved);
	}

	private AppUser mentor(String name, int meetingMinutes) {
		AppUser saved = user(name, UserRole.MENTOR);
		MentorProfile profile = MentorProfile.blankFor(saved, 1);
		profile.setDefaultMeetingDurationMinutes(meetingMinutes);
		mentorProfileRepository.saveAndFlush(profile);
		return saved;
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@request-decision.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "request-decision-test-uid"), null,
				List.of());
	}
}
