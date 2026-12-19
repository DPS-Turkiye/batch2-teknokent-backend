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
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorAvailabilitySlot;
import com.dps.teknokent.entity.Organization;

import jakarta.persistence.EntityManager;

@DataJpaTest
class InstantBookingQueryTest {

	@Autowired
	private MeetingRepository meetingRepository;

	@Autowired
	private EntityManager entityManager;

	private Organization startup;
	private Organization otherStartup;
	private AppUser mentor;
	private AppUser otherMentor;
	private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	@BeforeEach
	void setUp() {
		startup = organization("Kuantum");
		otherStartup = organization("Robotik");
		mentor = user("mentor-instant@tekno.com", "Mentor");
		otherMentor = user("mentor-instant-2@tekno.com", "Diğer Mentor");
	}

	@Test
	void anUpcomingBookingIsHeldAndKeepsItsTopicAndNote() {
		Meeting booked = booking(startup, mentor, now.plus(2, ChronoUnit.DAYS));
		entityManager.clear();

		assertThat(holds(startup, mentor)).isTrue();
		Meeting stored = meetingRepository.findById(booked.getId()).orElseThrow();
		assertThat(stored.isInstantBooking()).isTrue();
		assertThat(stored.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(stored.getAgenda()).isEqualTo("Yatırım turu");
		assertThat(stored.getBookingNote()).isEqualTo("Sunumumuza bakabilir misiniz?");
		assertThat(stored.getMentorshipRequest()).isNull();
	}

	@Test
	void aCancelledBookingIsNotHeldSoTheStartupCanBookAgain() {
		Meeting booked = booking(startup, mentor, now.plus(2, ChronoUnit.DAYS));
		meetingRepository.cancelIfUpcoming(booked.getId(), mentor, MeetingCancelCategory.SCHEDULE_CONFLICT,
				"Seyahatteyim", now, now.plus(Duration.ofHours(24)));
		entityManager.clear();

		assertThat(holds(startup, mentor)).isFalse();
	}

	@Test
	void aBookingThatHasStartedIsNoLongerHeld() {
		booking(startup, mentor, now.minus(10, ChronoUnit.MINUTES));

		assertThat(holds(startup, mentor)).isFalse();
	}

	@Test
	void anotherStartupsBookingAnotherMentorsAndAnOrdinaryMeetingAreNotHeld() {
		booking(otherStartup, mentor, now.plus(2, ChronoUnit.DAYS));
		booking(startup, otherMentor, now.plus(3, ChronoUnit.DAYS));
		Meeting ordinary = booking(startup, mentor, now.plus(4, ChronoUnit.DAYS));
		ordinary.setInstantBooking(false);
		entityManager.flush();

		assertThat(holds(startup, mentor)).isFalse();
		assertThat(holds(otherStartup, mentor)).isTrue();
		assertThat(holds(startup, otherMentor)).isTrue();
	}

	private boolean holds(Organization team, AppUser withMentor) {
		return meetingRepository.existsByMentorIdAndOrganizationIdAndInstantBookingTrueAndStatusAndScheduledAtAfter(
				withMentor.getId(), team.getId(), MeetingStatus.SCHEDULED, now);
	}

	private Meeting booking(Organization team, AppUser withMentor, Instant startsAt) {
		MentorAvailabilitySlot slot = new MentorAvailabilitySlot();
		slot.setMentor(withMentor);
		slot.setStartsAt(startsAt);
		slot.setDurationMinutes(45);
		Meeting meeting = Meeting.forInstantBooking(team, withMentor, slot, " Yatırım turu ",
				"Sunumumuza bakabilir misiniz?");
		entityManager.persist(meeting);
		entityManager.flush();
		return meeting;
	}

	private Organization organization(String name) {
		Organization organization = new Organization();
		organization.setName(name);
		entityManager.persist(organization);
		return organization;
	}

	private AppUser user(String email, String name) {
		AppUser user = new AppUser();
		user.setEmail(email);
		user.setFullName(name);
		user.setRole(UserRole.MENTOR);
		entityManager.persist(user);
		return user;
	}
}
