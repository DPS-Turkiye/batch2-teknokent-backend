package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.EmailSuppressionReason;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilityRuleRequest;
import com.dps.teknokent.dto.requests.UpdateMentorAvailabilitySettingsRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorHoursAnnouncement;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.NotificationPreference;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.MentorHoursAnnouncementRepository;
import com.dps.teknokent.service.EmailSuppressionService;
import com.dps.teknokent.service.MailService;
import com.dps.teknokent.service.MentorAvailabilityHorizonService;
import com.dps.teknokent.service.MentorHoursMailService;
import com.dps.teknokent.service.MentorProfileService;
import com.dps.teknokent.util.Sha256;

import jakarta.persistence.EntityManager;

/**
 * A mentor's saves through the real services and database to the mails about their new hours, switched on: who is
 * written to. Only the mail provider is replaced, and waiting is moving the recorded change back in time. Each save
 * commits, so the test cleans up after itself.
 */
@SpringBootTest
@TestPropertySource(properties = { "app.mail.new-hours.enabled=true", "app.mail.new-hours.interval-ms=86400000" })
class MentorHoursMailIntegrationTest {

	private record Mail(String to, String subject, String body, String html, String unsubscribePath) {
	}

	@Autowired
	private MentorProfileService mentorProfileService;
	@Autowired
	private MentorHoursMailService hoursMailService;
	@Autowired
	private MentorAvailabilityHorizonService horizonService;
	@Autowired
	private EmailSuppressionService suppressionService;
	@Autowired
	private MentorHoursAnnouncementRepository announcementRepository;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@MockitoBean
	private MailService mailService;

	private final List<Object> persisted = new ArrayList<>();
	private final List<Mail> mails = new ArrayList<>();

	private AppUser admin;
	private AppUser mentor;
	private MentorProfile profile;
	private Program program;
	private Organization terra;

	@BeforeEach
	void setUp() {
		when(mailService.link(anyString())).thenAnswer(call -> "https://menton.test" + call.getArgument(0));
		doAnswer(call -> {
			if (call.<BooleanSupplier>getArgument(4).getAsBoolean()) {
				mails.add(new Mail(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3),
						call.getArgument(5)));
			}
			return null;
		}).when(mailService).sendAfterCommit(anyString(), anyString(), anyString(), any(), any(), any());
		inTransaction(() -> {
			admin = user("Yönetici", "admin", UserRole.ADMIN, null);
			mentor = user("Ayşe Yılmaz", "ayse", UserRole.MENTOR, null);
			profile = persist(profile(mentor));
			program = program("METU Stars", ProgramStatus.ACTIVE, null);
			join(mentor, program, ProgramMentorStatus.ACCEPTED);
			terra = team("Terra", program);
			user("Mert Aydın", "mert", UserRole.MENTEE, terra);
		});
	}

	@AfterEach
	void tearDown() {
		inTransaction(() -> {
			for (String owned : List.of("MentorAvailabilitySlot", "MentorAvailabilityRule")) {
				entityManager.createQuery("delete from " + owned + " o where o.mentor.id = :id")
						.setParameter("id", mentor.getId()).executeUpdate();
			}
			for (String owned : List.of("MentorHoursAnnouncement", "MentorAvailabilityWeek")) {
				entityManager.createQuery("delete from " + owned + " o where o.mentorId = :id")
						.setParameter("id", mentor.getId()).executeUpdate();
			}
			entityManager.createQuery("delete from EmailSuppression s where s.addressHash = :hash")
					.setParameter("hash", Sha256.hex(address("unsubscribed"))).executeUpdate();
			entityManager.createQuery("update AppUser u set u.organization = null where u.email like :ours")
					.setParameter("ours", address("%")).executeUpdate();
			for (Object created : persisted.reversed()) {
				Object saved = entityManager.find(created.getClass(),
						entityManager.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(created));
				if (saved != null) {
					entityManager.remove(saved);
				}
			}
		});
	}

	@Test
	void aMenteeHearsOnceAboutASittingOfSavesWithALinkToTheMentorAndAWayOut() {
		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		mentorProfileService.createAvailabilityRule(mentor.getId(), rule(DayOfWeek.THURSDAY, 10, 11));
		passQuietTime();
		hoursMailService.sendDueMails();

		assertThat(mails).singleElement().satisfies(mail -> {
			assertThat(mail.to()).isEqualTo(address("mert"));
			assertThat(mail.subject()).isEqualTo("menton: Ayşe Yılmaz yeni görüşme saatleri açtı");
			String page = "https://menton.test/mentors/" + mentor.getId();
			assertThat(mail.body())
					.startsWith("Merhaba Mert Aydın,\n\nMentor Ayşe Yılmaz yeni görüşme saatleri açtı:\n")
					.contains(" Salı: 14:00–16:00\n", " Perşembe: 10:00–11:00\n", "\n" + page + "\n")
					.containsPattern("\nve \\d gün daha\n");
			assertThat(mail.html()).contains("href=\"" + page + "\"", ">Mentorluk talebi gönder</a>", "Salı: 14:00");
			assertThat(mail.unsubscribePath()).isEqualTo("/settings/notifications");
		});
	}

	@Test
	void theSameHoursSavedAgainAndTheWeeksTheJobAddsAreNotNews() {
		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		// As if the hours were from before this mail existed.
		inTransaction(announcementRepository::deleteAll);

		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		horizonService.extendAll();
		passQuietTime();
		hoursMailService.sendDueMails();

		assertThat(mails).isEmpty();
	}

	@Test
	void onlyTheMenteesWhoCouldAskThisMentorTodayHearOfIt() {
		inTransaction(() -> {
			// Terra is also in a second program of the mentor's; its people still hear once.
			Program second = program("İkinci Program", ProgramStatus.ACTIVE, null);
			join(mentor, second, ProgramMentorStatus.ACCEPTED);
			startup(terra, second);
			user("Jane Doe", "jane", UserRole.MENTEE, team("Lumen", second)).setPreferredLanguage(AppLanguage.EN);

			user("Ece Kaya", "pending", UserRole.MENTEE, terra).setStatus(UserAccountStatus.PENDING);
			user("Selin Aksoy", "advisor", UserRole.ACADEMICIAN, terra);
			user("Koordinatör", "staff", UserRole.MENTEE, terra)
					.grant(UserRole.COORDINATOR, PermissionSource.ADMIN, Instant.now());
			user("Can Er", "unsubscribed", UserRole.MENTEE, terra);
			AppUser optedOut = user("Deniz Ak", "opted-out", UserRole.MENTEE, terra);
			NotificationPreference preference = NotificationPreference.defaultsFor(optedOut.getId());
			preference.setMeetingReminders(false);
			persist(preference);

			Organization waiting = team("Onay Bekleyen", program);
			waiting.setApprovalStatus(UserAccountStatus.PENDING);
			user("Waiting Team", "waiting-team", UserRole.MENTEE, waiting);
			// In the mentor's program, but the team works in another one now and can ask only its mentors.
			Organization elsewhere = team("Başka Yerde", program);
			elsewhere.setActiveProgramId(program("Başka Program", ProgramStatus.ACTIVE, null).getId());
			user("Elsewhere", "elsewhere", UserRole.MENTEE, elsewhere);
			user("Programsız", "outside", UserRole.MENTEE, null);

			Program declined = program("Davet", ProgramStatus.ACTIVE, null);
			join(mentor, declined, ProgramMentorStatus.PENDING);
			user("Invited", "invited", UserRole.MENTEE, team("Davet Takımı", declined));
			Program over = program("Biten", ProgramStatus.COMPLETED, null);
			join(mentor, over, ProgramMentorStatus.ACCEPTED);
			user("Over", "over", UserRole.MENTEE, team("Biten Takım", over));
			Program past = program("Tarihi Geçen", ProgramStatus.ACTIVE, LocalDate.now(ZoneOffset.UTC)
					.minusDays(3));
			join(mentor, past, ProgramMentorStatus.ACCEPTED);
			user("Past", "past", UserRole.MENTEE, team("Geçen Takım", past));
		});
		suppressionService.suppress(address("unsubscribed"), EmailSuppressionReason.UNSUBSCRIBED);

		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		passQuietTime();
		hoursMailService.sendDueMails();

		assertThat(mails).extracting(Mail::to).containsExactlyInAnyOrder(address("mert"), address("jane"));
		assertThat(mails).filteredOn(mail -> mail.to().equals(address("jane"))).singleElement()
				.satisfies(mail -> {
					assertThat(mail.subject()).isEqualTo("menton: Ayşe Yılmaz opened new meeting times");
					assertThat(mail.body()).contains("Tuesday, ", ": 14:00–16:00\n");
				});
	}

	@Test
	void aMentorWhoIsAlsoOnATeamDoesNotHearOfTheirOwnHours() {
		inTransaction(() -> {
			mentor = entityManager.merge(mentor);
			mentor.grant(UserRole.MENTEE, PermissionSource.ADMIN, Instant.now());
			mentor.setOrganization(terra);
		});

		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		passQuietTime();
		hoursMailService.sendDueMails();

		assertThat(mails).extracting(Mail::to).containsExactly(address("mert"));
	}

	@Test
	void aFullMentorsHoursAreNotAnnounced() {
		inTransaction(() -> {
			entityManager.merge(profile).setMenteeCapacity(1);
			Mentorship mentorship = new Mentorship();
			mentorship.setOrganization(team("Dolu", null));
			mentorship.setMentor(mentor);
			mentorship.setStatus(MentorshipStatus.ACTIVE);
			mentorship.setStartDate(LocalDate.of(2026, 9, 1));
			persist(mentorship);
		});

		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		passQuietTime();
		hoursMailService.sendDueMails();

		assertThat(mails).isEmpty();
	}

	@Test
	void aMentorWhoPausedNewRequestsIsNotAnnounced() {
		saveHours(rule(DayOfWeek.TUESDAY, 14, 16));
		inTransaction(() -> entityManager.merge(profile).setRequestsPaused(true));
		passQuietTime();
		hoursMailService.sendDueMails();

		assertThat(mails).isEmpty();
	}

	private void saveHours(CreateMentorAvailabilityRuleRequest rule) {
		mentorProfileService.updateAvailabilitySettings(mentor.getId(),
				new UpdateMentorAvailabilitySettingsRequest(List.of(rule), List.of(), null, 60, 15));
	}

	private static CreateMentorAvailabilityRuleRequest rule(DayOfWeek day, int from, int to) {
		return new CreateMentorAvailabilityRuleRequest(day, LocalTime.of(from, 0), LocalTime.of(to, 0), 60);
	}

	private void passQuietTime() {
		inTransaction(() -> {
			MentorHoursAnnouncement row = announcementRepository.findById(mentor.getId()).orElseThrow();
			row.setChangedAt(row.getChangedAt().minus(Duration.ofMinutes(16)));
		});
	}

	private static String address(String name) {
		return name + "@hours-mail.test";
	}

	private AppUser user(String fullName, String name, UserRole role, Organization team) {
		AppUser user = new AppUser();
		user.setFullName(fullName);
		user.setEmail(address(name));
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		user.setOrganization(team);
		return persist(user);
	}

	private Program program(String name, ProgramStatus status, LocalDate endDate) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(status);
		created.setEndDate(endDate);
		return persist(created);
	}

	private Organization team(String name, Program joined) {
		Organization team = new Organization();
		team.setName(name);
		persist(team);
		if (joined != null) {
			startup(team, joined);
		}
		return team;
	}

	private void startup(Organization team, Program joined) {
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(joined.getId());
		startup.setOrganizationId(team.getId());
		startup.setCreatedAt(Instant.now());
		persist(startup);
	}

	private void join(AppUser who, Program joined, ProgramMentorStatus status) {
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(joined.getId());
		membership.setMentorId(who.getId());
		membership.setStatus(status);
		membership.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		membership.setCreatedAt(Instant.now());
		persist(membership);
	}

	private static MentorProfile profile(AppUser mentor) {
		MentorProfile profile = new MentorProfile();
		profile.setUser(mentor);
		profile.setInitials("AY");
		profile.setProfessionalTitle("Mentor");
		profile.setCompany("Teknokent");
		profile.setAvailabilityLabel("Mentorluğa açık");
		profile.setResponseTimeLabel("~48 saat");
		profile.setMeetingMode("Online");
		profile.setCommunicationPreference("Mesajlaşma");
		profile.setMentoringStyle("İşbirlikçi");
		profile.setFitLabel("Yüksek");
		profile.setExperienceLevel("10 yıl");
		profile.setSectorExperience("SaaS");
		profile.setStartupStages("MVP");
		return profile;
	}

	private <T> T persist(T entity) {
		entityManager.persist(entity);
		persisted.add(entity);
		return entity;
	}

	private void inTransaction(Runnable work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
	}
}
