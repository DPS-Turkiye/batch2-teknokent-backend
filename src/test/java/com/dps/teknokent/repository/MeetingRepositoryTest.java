package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;

import jakarta.persistence.EntityManager;

@DataJpaTest
class MeetingRepositoryTest {

	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private EntityManager entityManager;

	@Test
	void markEndedAtProviderClosesOnlyMeetingsThatHaveStarted() {
		Instant now = Instant.parse("2026-12-03T11:00:00Z");
		Meeting started = meeting(now.minus(1, ChronoUnit.MINUTES));
		Meeting startsSoon = meeting(now.plus(2, ChronoUnit.MINUTES));
		entityManager.flush();

		int closed = meetingRepository.markEndedAtProvider(List.of(started.getId(), startsSoon.getId()), now);
		entityManager.clear();

		assertThat(closed).isEqualTo(1);
		assertThat(meetingRepository.findById(started.getId())).get()
				.extracting(Meeting::getStatus).isEqualTo(MeetingStatus.COMPLETED);
		assertThat(meetingRepository.findById(startsSoon.getId())).get().satisfies(meeting -> {
			assertThat(meeting.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
			assertThat(meeting.getBotDispatchedAt()).isNull();
		});
	}

	@Test
	void markBotResentRestartsTheJoinGraceOnlyOfMeetingsStillRunning() {
		Instant now = Instant.parse("2026-12-09T07:05:00Z");
		Instant firstSend = now.minus(7, ChronoUnit.MINUTES);
		Meeting running = meeting(now.minus(5, ChronoUnit.MINUTES));
		running.setBotDispatchedAt(firstSend);
		Meeting cancelled = meeting(now.minus(4, ChronoUnit.MINUTES));
		cancelled.setBotDispatchedAt(firstSend);
		cancelled.setStatus(MeetingStatus.CANCELLED);
		Meeting neverSent = meeting(now.minus(3, ChronoUnit.MINUTES));
		entityManager.flush();

		int resent = meetingRepository.markBotResent(
				List.of(running.getId(), cancelled.getId(), neverSent.getId()), now);
		entityManager.clear();

		assertThat(resent).isEqualTo(1);
		assertThat(meetingRepository.findById(running.getId())).get()
				.extracting(Meeting::getBotDispatchedAt).isEqualTo(now);
		assertThat(meetingRepository.findById(cancelled.getId())).get()
				.extracting(Meeting::getBotDispatchedAt).isEqualTo(firstSend);
		assertThat(meetingRepository.findById(neverSent.getId())).get()
				.extracting(Meeting::getBotDispatchedAt).isNull();
	}

	@Test
	void clearBotDispatchedReopensOnlyScheduledMeetingsMarkedAsSent() {
		Instant now = Instant.parse("2026-12-09T15:01:00Z");
		Instant sent = now.minus(3, ChronoUnit.MINUTES);
		Meeting scheduled = meeting(now.minus(1, ChronoUnit.MINUTES));
		scheduled.setBotDispatchedAt(sent);
		Meeting completed = meeting(now.minus(2, ChronoUnit.MINUTES));
		completed.setBotDispatchedAt(sent);
		completed.setStatus(MeetingStatus.COMPLETED);
		entityManager.flush();

		int reopened = meetingRepository.clearBotDispatched(List.of(scheduled.getId(), completed.getId()), now);
		entityManager.clear();

		assertThat(reopened).isEqualTo(1);
		assertThat(meetingRepository.findById(scheduled.getId())).get()
				.extracting(Meeting::getBotDispatchedAt).isNull();
		assertThat(meetingRepository.findById(completed.getId())).get()
				.extracting(Meeting::getBotDispatchedAt).isEqualTo(sent);
	}

	@Test
	void findMentorStartsCountsASessionOnceAndLeavesOutCancelledMeetingsAndOtherTimes() {
		Instant monday = Instant.parse("2026-12-14T07:00:00Z");
		Meeting session = meeting(monday);
		AppUser mentor = session.getMentor();
		Meeting sessionCopy = meetingWith(mentor, monday);
		Meeting held = meetingWith(mentor, monday.plus(1, ChronoUnit.DAYS));
		held.setStatus(MeetingStatus.COMPLETED);
		meetingWith(mentor, monday.plus(2, ChronoUnit.DAYS)).setStatus(MeetingStatus.CANCELLED);
		meetingWith(mentor, monday.plus(8, ChronoUnit.DAYS));
		meeting(monday.plus(3, ChronoUnit.DAYS));
		entityManager.flush();

		List<MeetingRepository.MentorStart> starts = meetingRepository.findMentorStarts(List.of(mentor.getId()),
				monday, monday.plus(7, ChronoUnit.DAYS));

		assertThat(sessionCopy.getScheduledAt()).isEqualTo(session.getScheduledAt());
		assertThat(starts).extracting(MeetingRepository.MentorStart::getScheduledAt)
				.containsExactlyInAnyOrder(monday, held.getScheduledAt());
		assertThat(starts).extracting(MeetingRepository.MentorStart::getMentorId).containsOnly(mentor.getId());
	}

	private Meeting meetingWith(AppUser mentor, Instant scheduledAt) {
		Organization organization = new Organization();
		organization.setName("Kubit");
		entityManager.persist(organization);
		Meeting meeting = new Meeting();
		meeting.setOrganization(organization);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(scheduledAt);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		entityManager.persist(meeting);
		return meeting;
	}

	private Meeting meeting(Instant scheduledAt) {
		Organization organization = new Organization();
		organization.setName("Kubit");
		entityManager.persist(organization);
		AppUser mentor = new AppUser();
		mentor.setEmail("mentor-" + scheduledAt.toEpochMilli() + "@tekno.com");
		mentor.setFullName("Mentor");
		mentor.setRole(UserRole.MENTOR);
		entityManager.persist(mentor);
		Meeting meeting = new Meeting();
		meeting.setOrganization(organization);
		meeting.setMentor(mentor);
		meeting.setScheduledAt(scheduledAt);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setTranscribeRequested(true);
		meeting.setMeetLink("https://meet.google.com/abc-defg-hij");
		entityManager.persist(meeting);
		return meeting;
	}
}
