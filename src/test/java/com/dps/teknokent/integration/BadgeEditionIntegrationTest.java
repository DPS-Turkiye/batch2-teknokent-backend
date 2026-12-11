package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.dps.teknokent.domain.BadgeCode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.UserBadge;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.UserBadgeRepository;
import com.dps.teknokent.service.AchievementBackfill;
import com.dps.teknokent.service.MeetingService;

/**
 * The mentor's "Görüşme yapıldı" is on a path both editions share, so it is followed here to what it leaves behind:
 * the first-session badge and its notification in the ODTÜ edition, neither in Teknokent's.
 */
class BadgeEditionIntegrationTest {

	@Nested
	@SpringBootTest(properties = "app.edition=TEKNOKENT")
	class TeknokentEdition extends ConfirmedSession {

		@Autowired
		private AchievementBackfill backfill;

		@Test
		void aConfirmedSessionEarnsNoBadgeAndSendsNoNotification() {
			confirmHeld();
			// The next start of the server looks at the same session again.
			backfill.onStartup();

			assertThat(badges()).isEmpty();
			assertThat(notifications()).isEmpty();
		}
	}

	@Nested
	@SpringBootTest(properties = "app.edition=ODTU")
	class OdtuEdition extends ConfirmedSession {

		@Test
		void aConfirmedSessionStillEarnsTheBadgeAndTellsTheMentor() {
			confirmHeld();

			assertThat(badges()).extracting(UserBadge::getBadgeCode).containsExactly(BadgeCode.FIRST_SESSION);
			assertThat(notifications()).extracting(Notification::getCategory)
					.containsExactly(NotificationCategory.BADGE);
		}
	}

	/** Not transactional: the badges are looked at only after the confirmation commits. */
	abstract static class ConfirmedSession {

		@Autowired
		private AppUserRepository userRepository;
		@Autowired
		private OrganizationRepository organizationRepository;
		@Autowired
		private MeetingRepository meetingRepository;
		@Autowired
		private UserBadgeRepository badgeRepository;
		@Autowired
		private NotificationRepository notificationRepository;
		@Autowired
		private MeetingService meetingService;

		private AppUser mentor;
		private Organization team;
		private Meeting meeting;

		@BeforeEach
		void aSessionThatHasStarted() {
			AppUser person = new AppUser();
			person.setFullName("Deniz Mentor");
			person.setEmail(UUID.randomUUID() + "@badge-edition.test");
			person.setRole(UserRole.MENTOR);
			person.setStatus(UserAccountStatus.APPROVED);
			mentor = userRepository.saveAndFlush(person);

			Organization startup = new Organization();
			startup.setName("Terra");
			team = organizationRepository.saveAndFlush(startup);

			Meeting started = new Meeting();
			started.setOrganization(team);
			started.setMentor(mentor);
			started.setScheduledAt(Instant.now().minus(2, ChronoUnit.HOURS));
			started.setDurationMinutes(60);
			started.setStatus(MeetingStatus.SCHEDULED);
			meeting = meetingRepository.saveAndFlush(started);
		}

		@AfterEach
		void cleanUp() {
			badgeRepository.deleteAll(badges());
			notificationRepository.deleteAll(notifications());
			meetingRepository.deleteById(meeting.getId());
			organizationRepository.deleteById(team.getId());
			userRepository.deleteById(mentor.getId());
		}

		void confirmHeld() {
			meetingService.confirmHeld(meeting.getId(), mentor.getId(), true);
		}

		List<UserBadge> badges() {
			return badgeRepository.findByUserIdOrderByAwardedAtDesc(mentor.getId());
		}

		List<Notification> notifications() {
			return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(mentor.getId());
		}
	}
}
