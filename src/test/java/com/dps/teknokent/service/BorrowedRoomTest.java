package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.OrganizationRepository;

/**
 * A team's own meeting in a room where a mentor meets another team. Read back without a transaction, as the bot
 * scheduler does.
 */
@SpringBootTest
class BorrowedRoomTest {

	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@MockitoBean
	private StringRedisTemplate redisTemplate;

	private final Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
	private final Organization mentoredTeam = new Organization();
	private final Organization otherTeam = new Organization();
	private final AppUser mentor = new AppUser();
	private Meeting mentored;
	private Meeting mentoredTeamsOwn;
	private Meeting otherTeamsOwn;

	@BeforeEach
	void threeMeetingsStartTogetherInOneRoom() {
		mentoredTeam.setName("Mentored team");
		organizationRepository.save(mentoredTeam);
		otherTeam.setName("Other team");
		organizationRepository.save(otherTeam);
		mentor.setEmail(UUID.randomUUID() + "@example.com");
		mentor.setFullName("Room owner");
		mentor.setRole(UserRole.MENTOR);
		userRepository.save(mentor);
		mentored = meeting(mentoredTeam, mentor);
		mentoredTeamsOwn = meeting(mentoredTeam, null);
		otherTeamsOwn = meeting(otherTeam, null);
	}

	@AfterEach
	void leaveNothingBehind() {
		meetingRepository.deleteAll(List.of(mentored, mentoredTeamsOwn, otherTeamsOwn));
		userRepository.delete(mentor);
		organizationRepository.deleteAll(List.of(mentoredTeam, otherTeam));
	}

	@Test
	void itIsNoCopyOfTheOtherTeamsSession() {
		assertThat(session(mentored)).containsExactlyInAnyOrder(mentored.getId(), mentoredTeamsOwn.getId());
		assertThat(session(otherTeamsOwn)).containsExactly(otherTeamsOwn.getId());
	}

	@Test
	void onlyTheOtherTeamsMeetingBorrowsTheRoom() {
		assertThat(borrows(otherTeamsOwn)).isTrue();
		assertThat(borrows(mentoredTeamsOwn)).isFalse();
		assertThat(borrows(mentored)).isFalse();
	}

	@Test
	void aCancelledMentorMeetingLeavesTheRoomToTheTeam() {
		mentored.setStatus(MeetingStatus.CANCELLED);
		meetingRepository.save(mentored);

		assertThat(borrows(otherTeamsOwn)).isFalse();
	}

	private List<UUID> session(Meeting meeting) {
		return MeetingRooms.of(stored(meeting), meetingRepository).stream().map(Meeting::getId).toList();
	}

	private boolean borrows(Meeting meeting) {
		return MeetingRooms.isInAnotherTeamsRoom(stored(meeting), meetingRepository);
	}

	private Meeting stored(Meeting meeting) {
		return meetingRepository.findById(meeting.getId()).orElseThrow();
	}

	private Meeting meeting(Organization team, @Nullable AppUser with) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(team);
		meeting.setMentor(with);
		meeting.setScheduledAt(start);
		meeting.setDurationMinutes(60);
		meeting.setMeetLink("https://meet.google.com/bor-rowe-dro");
		meeting.setStatus(MeetingStatus.SCHEDULED);
		return meetingRepository.save(meeting);
	}
}
