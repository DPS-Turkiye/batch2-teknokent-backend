package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.provider.ProviderTranscriptResponse;
import com.dps.teknokent.dto.provider.ProviderTranscriptSegment;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingAssistantShareRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.OrganizationRepository;

/** One bot that stayed for two teams back to back on a mentor's link: who gets which words. */
@SpringBootTest
class SharedRoomRecordingTest {

	private static final String ROOM = "two-team-bot";

	@Autowired
	private MeetingRecordingFinisher finisher;
	@Autowired
	private AssistantService assistantService;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MeetingAssistantShareRepository shareRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@MockitoBean
	private MeetingProviderClient provider;
	@MockitoBean
	private TranscriptCleanupService cleanup;
	@MockitoBean
	private MeetingReportService reports;
	/** Not configured, so the transcripts are kept in the database. */
	@MockitoBean
	private ObjectStorage storage;
	@MockitoBean
	private StringRedisTemplate redisTemplate;

	private final Instant secondStart = Instant.now().minus(50, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
	private Meeting first;
	private Meeting second;
	private AppUser secondMember;

	@BeforeEach
	void oneBotHeardBothTeams() {
		AppUser mentor = user(UserRole.MENTOR, null);
		first = meeting(mentor, team("First Team"), secondStart.minus(60, ChronoUnit.MINUTES));
		Organization secondTeam = team("Second Team");
		secondMember = user(UserRole.MENTEE, secondTeam);
		second = meeting(mentor, secondTeam, secondStart);
		when(cleanup.clean(any())).thenAnswer(call -> call.getArgument(0));
		when(provider.getTranscript("google_meet", ROOM)).thenReturn(new ProviderTranscriptResponse(List.of(
				said("s1", "Birinci takımın sırrı", secondStart.minus(20, ChronoUnit.MINUTES)),
				said("s2", "İkinci takımın sırrı", secondStart.plus(10, ChronoUnit.MINUTES)))));
	}

	@AfterEach
	void leaveNothingBehind() {
		for (Meeting meeting : List.of(first, second)) {
			shareRepository.findByMeetingId(meeting.getId()).ifPresent(shareRepository::delete);
			meetingRepository.delete(meeting);
		}
	}

	@Test
	void eachTeamsNotebookGetsOnlyItsOwnMeeting() {
		finisher.finish(List.of(first.getId(), second.getId()), "google_meet", ROOM, Duration.ZERO);

		assertThat(transcriptOf(first)).contains("Birinci takımın sırrı").doesNotContain("İkinci");
		assertThat(transcriptOf(second)).contains("İkinci takımın sırrı").doesNotContain("Birinci");
		verify(reports).generate(argThat(lines -> lines.size() == 1 && "Birinci takımın sırrı".equals(lines.getFirst()
				.text())));
		verify(reports).generate(argThat(lines -> lines.size() == 1 && "İkinci takımın sırrı".equals(lines.getFirst()
				.text())));
	}

	@Test
	void theSecondTeamReadsOnlyItsOwnWordsOnTheAssistantPage() {
		assertThat(assistantService.getTranscript(secondMember.getId(), "google_meet", ROOM).segments())
				.singleElement()
				.satisfies(line -> assertThat(line.text()).isEqualTo("İkinci takımın sırrı"));
	}

	@Test
	void theSecondTeamReadsNothingOfTheFirstWhileItWaitsForItsStart() {
		second.setScheduledAt(Instant.now().plus(3, ChronoUnit.MINUTES));
		meetingRepository.save(second);

		assertThat(assistantService.getTranscript(secondMember.getId(), "google_meet", ROOM).segments()).isEmpty();
	}

	private String transcriptOf(Meeting meeting) {
		return shareRepository.findByMeetingId(meeting.getId()).orElseThrow().getTranscript();
	}

	private static ProviderTranscriptSegment said(String id, String text, Instant at) {
		return new ProviderTranscriptSegment(id, "Konuşan", text, (double) at.getEpochSecond());
	}

	private Meeting meeting(AppUser mentor, Organization team, Instant start) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(start);
		meeting.setDurationMinutes(60);
		meeting.setMeetLink("https://meet.google.com/" + ROOM);
		meeting.setTranscribeRequested(true);
		meeting.setBotDispatchedAt(start.minus(2, ChronoUnit.MINUTES));
		meeting.setStatus(MeetingStatus.COMPLETED);
		return meetingRepository.save(meeting);
	}

	private Organization team(String name) {
		Organization team = new Organization();
		team.setName(name);
		return organizationRepository.save(team);
	}

	private AppUser user(UserRole role, Organization team) {
		AppUser user = new AppUser();
		user.setEmail(UUID.randomUUID() + "@example.com");
		user.setFullName("Shared room " + role);
		user.setRole(role);
		user.setOrganization(team);
		return userRepository.save(user);
	}
}
