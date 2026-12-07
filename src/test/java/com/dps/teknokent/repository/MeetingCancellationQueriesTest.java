package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;

import jakarta.persistence.EntityManager;

@DataJpaTest
class MeetingCancellationQueriesTest {

	@Autowired
	private MeetingRepository meetingRepository;

	@Autowired
	private EntityManager entityManager;

	private Organization organization;
	private AppUser mentor;
	private AppUser mentee;
	private MentorshipRequest request;
	private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	@BeforeEach
	void setUp() {
		organization = new Organization();
		organization.setName("Teknokent");
		entityManager.persist(organization);

		mentor = user("mentor-cancel@tekno.com", "Mentor", UserRole.MENTOR, null);
		mentee = user("mentee-cancel@tekno.com", "Ece Mentee", UserRole.MENTEE, organization);

		request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setOrganization(organization);
		request.setMentor(mentor);
		request.setRequestedForName("Ece Mentee");
		request.setSupportArea("Ürün");
		request.setSummary("Ürün");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		request.setCreatedAt(now);
		request.setUpdatedAt(now);
		entityManager.persist(request);
		entityManager.flush();
	}

	@Test
	void cancelsAnUpcomingMeetingOnceAndRecordsWhoWhenAndWhy() {
		Meeting meeting = meeting(now.plus(3, ChronoUnit.DAYS));

		int first = meetingRepository.cancelIfUpcoming(meeting.getId(), mentee, MeetingCancelCategory.ILLNESS,
				"Ateşim var", now, now.plus(Duration.ofHours(24)));
		int second = meetingRepository.cancelIfUpcoming(meeting.getId(), mentor, MeetingCancelCategory.OTHER, null,
				now, now.plus(Duration.ofHours(24)));

		Meeting stored = meetingRepository.findById(meeting.getId()).orElseThrow();
		assertThat(first).isEqualTo(1);
		assertThat(second).isZero();
		assertThat(stored.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(stored.getCancelledBy().getId()).isEqualTo(mentee.getId());
		assertThat(stored.getCancelledAt()).isEqualTo(now);
		assertThat(stored.getCancelCategory()).isEqualTo(MeetingCancelCategory.ILLNESS);
		assertThat(stored.getCancelNote()).isEqualTo("Ateşim var");
		assertThat(stored.isCancelledLate()).isFalse();
	}

	@Test
	void aCancelWithinADayOfTheStartIsLate() {
		Meeting meeting = meeting(now.plus(5, ChronoUnit.HOURS));

		meetingRepository.cancelIfUpcoming(meeting.getId(), mentor, MeetingCancelCategory.EMERGENCY, null, now,
				now.plus(Duration.ofHours(24)));

		assertThat(meetingRepository.findById(meeting.getId()).orElseThrow().isCancelledLate()).isTrue();
	}

	@Test
	void leavesAMeetingThatHasStartedOrWasHeldAlone() {
		Meeting started = meeting(now.minus(10, ChronoUnit.MINUTES));
		Meeting held = unlinkedMeeting(now.plus(1, ChronoUnit.DAYS));
		held.setStatus(MeetingStatus.COMPLETED);
		entityManager.flush();

		assertThat(meetingRepository.cancelIfUpcoming(started.getId(), mentor, MeetingCancelCategory.OTHER, null,
				now, now.plus(Duration.ofHours(24)))).isZero();
		assertThat(meetingRepository.cancelIfUpcoming(held.getId(), mentor, MeetingCancelCategory.OTHER, null,
				now, now.plus(Duration.ofHours(24)))).isZero();
		assertThat(meetingRepository.findById(started.getId()).orElseThrow().getStatus())
				.isEqualTo(MeetingStatus.SCHEDULED);
	}

	@Test
	void aRequestWhoseMeetingWasCancelledCanBeBookedAgain() {
		Meeting cancelled = meeting(now.plus(2, ChronoUnit.DAYS));
		meetingRepository.cancelIfUpcoming(cancelled.getId(), mentor, MeetingCancelCategory.OTHER, null, now,
				now.plus(Duration.ofHours(24)));

		assertThat(meetingRepository.findLiveByMentorshipRequestId(request.getId())).isEmpty();
		assertThat(meetingRepository.existsByMentorshipRequestIdAndStatusNot(request.getId(),
				MeetingStatus.CANCELLED)).isFalse();

		Meeting rebooked = meeting(now.plus(4, ChronoUnit.DAYS));
		assertThat(meetingRepository.findLiveByMentorshipRequestId(request.getId())).map(Meeting::getId)
				.contains(rebooked.getId());
	}

	@Test
	void findsCancelledMeetingsWhoseBotWasAlreadySent() {
		Meeting withBot = meeting(now.plus(3, ChronoUnit.MINUTES));
		withBot.setBotDispatchedAt(now.minus(2, ChronoUnit.MINUTES));
		Meeting withoutBot = unlinkedMeeting(now.plus(1, ChronoUnit.DAYS));
		entityManager.flush();
		for (Meeting meeting : new Meeting[] { withBot, withoutBot }) {
			meetingRepository.cancelIfUpcoming(meeting.getId(), mentor, MeetingCancelCategory.OTHER, null, now,
					now.plus(Duration.ofHours(24)));
		}

		assertThat(meetingRepository.findByStatusAndBotDispatchedAtIsNotNullAndCancelledAtAfter(
				MeetingStatus.CANCELLED, now.minus(4, ChronoUnit.HOURS)))
				.extracting(Meeting::getId).containsExactly(withBot.getId());
	}

	@Test
	void aBotIsNotMarkedSentForACancelledMeeting() {
		Meeting meeting = meeting(now.plus(3, ChronoUnit.MINUTES));
		meetingRepository.cancelIfUpcoming(meeting.getId(), mentor, MeetingCancelCategory.OTHER, null, now,
				now.plus(Duration.ofHours(24)));

		assertThat(meetingRepository.markBotDispatched(java.util.List.of(meeting.getId()), now)).isZero();
	}

	private AppUser user(String email, String name, UserRole role, Organization team) {
		AppUser user = new AppUser();
		user.setEmail(email);
		user.setFullName(name);
		user.setRole(role);
		user.setOrganization(team);
		entityManager.persist(user);
		return user;
	}

	/** On the request; only one meeting of a request may be live at a time. */
	private Meeting meeting(Instant scheduledAt) {
		return persist(scheduledAt, request);
	}

	private Meeting unlinkedMeeting(Instant scheduledAt) {
		return persist(scheduledAt, null);
	}

	private Meeting persist(Instant scheduledAt, MentorshipRequest linkedTo) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(organization);
		meeting.setMentor(mentor);
		meeting.setMentorshipRequest(linkedTo);
		meeting.setScheduledAt(scheduledAt);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		entityManager.persist(meeting);
		entityManager.flush();
		return meeting;
	}
}
