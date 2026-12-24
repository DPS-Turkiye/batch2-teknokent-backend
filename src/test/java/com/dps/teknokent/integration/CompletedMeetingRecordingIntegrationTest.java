package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.TranscriptBotConstants;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.provider.ProviderBotSummary;
import com.dps.teknokent.dto.requests.LogMeetingRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.service.MeetingProviderClient;
import com.dps.teknokent.service.MeetingRecordingFinisher;
import com.dps.teknokent.service.MeetingRecordingService;
import com.dps.teknokent.service.MeetingService;

/** Completing a meeting while its bot records, over real transactions: what the provider is asked, and when. */
@SpringBootTest
class CompletedMeetingRecordingIntegrationTest {

	private static final String ROOM = "rec-done-now";
	private static final String LINK = "https://meet.google.com/" + ROOM;
	private static final long SOON = 5_000;

	@Autowired
	private MeetingService meetingService;
	@Autowired
	private MeetingRecordingService recordingService;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@MockitoBean
	private MeetingProviderClient provider;
	@MockitoBean
	private MeetingRecordingFinisher finisher;
	@MockitoBean
	private StringRedisTemplate redisTemplate;

	private Organization team;
	private AppUser mentor;
	private AppUser member;
	private Meeting meeting;

	@BeforeEach
	void aMeetingWhoseBotIsRecording() {
		team = new Organization();
		team.setName("Recorded Team");
		organizationRepository.save(team);
		mentor = user(UserRole.MENTOR, null);
		member = user(UserRole.MENTEE, team);
		meeting = recorded(Instant.now().minus(30, ChronoUnit.MINUTES));
		when(provider.findLatestBot("google_meet", ROOM)).thenReturn(botSentAt(meeting.getBotDispatchedAt()));
	}

	@AfterEach
	void leaveNoMeetingBehind() {
		meetingRepository.deleteAll(meetingRepository.findByMeetLinkContainingIgnoreCase(ROOM));
	}

	@Test
	void aTeamMemberCompletingTheMeetingStopsTheBotAfterTheSaveAndKeepsTheNotes() {
		AtomicBoolean transactionOpen = new AtomicBoolean(true);
		AtomicReference<MeetingStatus> savedAs = new AtomicReference<>();
		doAnswer(call -> {
			transactionOpen.set(TransactionSynchronizationManager.isActualTransactionActive());
			savedAs.set(meetingRepository.findById(meeting.getId()).orElseThrow().getStatus());
			return null;
		}).when(provider).stopBot("google_meet", ROOM);

		meetingService.update(meeting.getId(), member.getId(), completed());

		verifyNotesFollow(meeting.getId());
		assertThat(transactionOpen).isFalse();
		assertThat(savedAs).hasValue(MeetingStatus.COMPLETED);
	}

	@Test
	void loggingTheMeetingAsCompletedStopsTheBotAndKeepsTheNotes() {
		MentorshipRequest request = MentorshipRequest.forCalendarMeeting(member, team, mentor, "Gündem");
		requestRepository.save(request);
		meeting.setMentorshipRequest(request);
		meetingRepository.save(meeting);

		meetingService.logMeeting(request.getId(), new LogMeetingRequest(mentor.getId(), meeting.getScheduledAt(), 60,
				null, null, null, MeetingStatus.COMPLETED, null, null));

		verify(provider, timeout(SOON)).stopBot("google_meet", ROOM);
		verifyNotesFollow(meeting.getId());
	}

	@Test
	void aSaveThatRollsBackLeavesTheBotInTheRoom() {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			meetingService.update(meeting.getId(), member.getId(), completed());
			status.setRollbackOnly();
		});

		verify(provider, after(300).never()).stopBot(anyString(), anyString());
		assertThat(meetingRepository.findById(meeting.getId()).orElseThrow().getStatus())
				.isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void theSaveStandsWhenTheProviderFailsAndTheRecordingIsCollectedOnALaterTick() {
		doThrow(new ResourceAccessException("provider down")).doNothing().when(provider).stopBot("google_meet", ROOM);

		meetingService.update(meeting.getId(), member.getId(), completed());

		verify(provider, timeout(SOON)).stopBot("google_meet", ROOM);
		assertThat(meetingRepository.findById(meeting.getId()).orElseThrow().getStatus())
				.isEqualTo(MeetingStatus.COMPLETED);
		verify(finisher, after(300).never()).finishLater(any(), anyString(), anyString(), any());

		recordingService.collectWaiting();

		verifyNotesFollow(meeting.getId());
	}

	@Test
	void theBotStaysForTheNextMeetingInTheSameRoom() {
		recorded(Instant.now().plus(1, ChronoUnit.MINUTES));

		meetingService.update(meeting.getId(), member.getId(), completed());

		verifyNotesFollow(meeting.getId());
		verify(provider, never()).stopBot(anyString(), anyString());
	}

	private void verifyNotesFollow(UUID... meetingIds) {
		verify(finisher, timeout(SOON)).finishLater(List.of(meetingIds), "google_meet", ROOM,
				TranscriptBotConstants.FLUSH_WAIT);
	}

	private static ProviderBotSummary botSentAt(Instant at) {
		return new ProviderBotSummary(1L, "google_meet", ROOM, "active", null, at);
	}

	private static UpdateMeetingRequest completed() {
		return new UpdateMeetingRequest(null, null, MeetingStatus.COMPLETED, null, null, null);
	}

	private Meeting recorded(Instant start) {
		Meeting recorded = new Meeting();
		recorded.setOrganization(team);
		recorded.setMentor(mentor);
		recorded.setScheduledAt(start.truncatedTo(ChronoUnit.MILLIS));
		recorded.setDurationMinutes(60);
		recorded.setMeetLink(LINK);
		recorded.setTranscribeRequested(true);
		recorded.setBotDispatchedAt(start.minus(2, ChronoUnit.MINUTES));
		recorded.setStatus(MeetingStatus.SCHEDULED);
		return meetingRepository.save(recorded);
	}

	private AppUser user(UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setEmail(UUID.randomUUID() + "@example.com");
		user.setFullName("Recorded " + role);
		user.setRole(role);
		user.setOrganization(organization);
		return userRepository.save(user);
	}
}
