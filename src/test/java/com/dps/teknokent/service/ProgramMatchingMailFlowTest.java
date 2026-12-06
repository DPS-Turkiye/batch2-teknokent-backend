package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.PermissionSource;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;

/**
 * A match from the coordinator's screen down to {@link MailService}: the real mail and notification services, so
 * the test sees which addresses a match really writes to, not only which calls the matching service makes.
 */
@ExtendWith(MockitoExtension.class)
class ProgramMatchingMailFlowTest {

	private static final UUID COORDINATOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final String MENTOR_ASSIGNED = "Mentorunuz belirlendi";
	private static final String MATCHED_WITH_TEAM = "Yeni mentorluk eşleşmesi";

	@Mock
	private MailService mailService;
	@Mock
	private NotificationPreferenceService preferences;
	@Mock
	private NotificationRepository notificationRepository;
	@Mock
	private ApplicationEventPublisher eventPublisher;
	@Mock
	private CoordinatorProgramService coordinatorProgramService;
	@Mock
	private ProgramStartupRepository programStartupRepository;
	@Mock
	private ProgramMentorRepository programMentorRepository;
	@Mock
	private OrganizationRepository organizationRepository;
	@Mock
	private MentorshipRepository mentorshipRepository;
	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Mock
	private MentorProfileRepository mentorProfileRepository;
	@Mock
	private AppUserRepository appUserRepository;
	@Mock
	private MentorRecommendationService recommendationService;
	@Mock
	private PlatformTransactionManager transactionManager;

	private final Program program = program();
	private final Organization team = team();
	// A mentor who is also a mentee of the team they are matched with.
	private final AppUser mentor = user("Nihan Öztürk", "nihan@tekno.test", UserRole.MENTOR);
	private final AppUser founder = user("Mert Aydın", "mert@tekno.test", UserRole.MENTEE);
	private final AppUser member = user("Can Er", "can@tekno.test", UserRole.MENTEE);
	private final AppUser unapproved = user("Ece Kaya", "ece@tekno.test", UserRole.MENTEE);
	private final AppUser advisor = user("Selin Aksoy", "selin@tekno.test", UserRole.ACADEMICIAN);

	@BeforeEach
	void setUp() {
		mentor.grant(UserRole.MENTEE, PermissionSource.ADMIN, Instant.now());
		unapproved.setStatus(UserAccountStatus.PENDING);
		when(coordinatorProgramService.requireManagedProgram(COORDINATOR, PROGRAM_ID)).thenReturn(program);
		when(programStartupRepository.findByProgramIdAndOrganizationId(PROGRAM_ID, team.getId()))
				.thenReturn(Optional.of(startup()));
		when(organizationRepository.findById(team.getId())).thenReturn(Optional.of(team));
		when(programMentorRepository.findByProgramIdOrderByCreatedAtAsc(PROGRAM_ID)).thenReturn(List.of(pool()));
		when(appUserRepository.findById(mentor.getId())).thenReturn(Optional.of(mentor));
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(team.getId()))
				.thenReturn(List.of(member, founder, mentor, unapproved, advisor));
		lenient().when(mailService.link(anyString()))
				.thenAnswer(invocation -> "https://menton.com.tr" + invocation.getArgument(0));
	}

	@Test
	void withMatchMailsSwitchedOffTheMatchIsSavedAndNotifiedButNothingIsMailed() {
		match(false);

		verify(mentorshipRepository).save(any(Mentorship.class));
		assertThat(notifications()).isNotEmpty();
		verifyNoInteractions(mailService);
	}

	@Test
	void aMatchMailsTheMentorAndEachApprovedMenteeOnceAndNobodyElse() {
		when(preferences.allowsEmail(any(), any())).thenReturn(true);
		when(preferences.allowsEmail(member.getId(), NotificationCategory.GENERAL)).thenReturn(false);

		match(true);

		ArgumentCaptor<String> addresses = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<BooleanSupplier> wanted = ArgumentCaptor.forClass(BooleanSupplier.class);
		verify(mailService, atLeastOnce()).sendAfterCommit(addresses.capture(), anyString(), anyString(),
				wanted.capture());
		assertThat(addresses.getAllValues())
				.containsExactlyInAnyOrder("nihan@tekno.test", "mert@tekno.test", "can@tekno.test");
		// The reader's "all e-mails" switch is asked about the GENERAL category, and a no stops that reader's mail.
		List<Boolean> answers = wanted.getAllValues().stream().map(BooleanSupplier::getAsBoolean).toList();
		assertThat(answers.get(addresses.getAllValues().indexOf("can@tekno.test"))).isFalse();
		assertThat(answers.get(addresses.getAllValues().indexOf("mert@tekno.test"))).isTrue();
		verify(preferences).allowsEmail(member.getId(), NotificationCategory.GENERAL);
	}

	@Test
	void theMentorIsToldOnceAboutTheTeamAndNotThatTheyAreTheirOwnMentor() {
		match(true);

		List<Notification> sent = notifications();
		assertThat(titlesFor(sent, mentor)).containsExactly(MATCHED_WITH_TEAM);
		for (AppUser mentee : List.of(founder, member, unapproved)) {
			assertThat(titlesFor(sent, mentee)).containsExactly(MENTOR_ASSIGNED);
		}
		assertThat(titlesFor(sent, advisor)).isEmpty();
	}

	@Test
	void aMailThatFailsForOneReaderNeitherFailsTheMatchNorStopsTheOthersMail() {
		doThrow(new IllegalStateException("mail down")).when(mailService)
				.sendAfterCommit(anyString(), anyString(), anyString(), any());

		match(true);

		verify(mentorshipRepository).save(any(Mentorship.class));
		verify(mailService, times(3)).sendAfterCommit(anyString(), anyString(), anyString(), any());
	}

	private void match(boolean matchMailsOn) {
		NotificationMailer mailer = new NotificationMailer(mailService, preferences);
		// Activity mails on as well: a match must not mail through the notification path on top of its own mail.
		NotificationService notificationService = new NotificationService(notificationRepository, eventPublisher,
				new ActivityMailService(mailer, true));
		new ProgramMatchingService(coordinatorProgramService, programStartupRepository, programMentorRepository,
				organizationRepository, mentorshipRepository, mentorshipRequestRepository, mentorProfileRepository,
				appUserRepository, recommendationService, notificationService,
				new MatchProposalMailService(mailer, matchMailsOn), transactionManager)
				.match(COORDINATOR, PROGRAM_ID, team.getId(), mentor.getId());
	}

	private List<Notification> notifications() {
		ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
		verify(notificationRepository, atLeastOnce()).save(saved.capture());
		return saved.getAllValues();
	}

	private static List<String> titlesFor(List<Notification> sent, AppUser reader) {
		return sent.stream()
				.filter(notification -> notification.getRecipient().getId().equals(reader.getId()))
				.map(Notification::getTitle)
				.toList();
	}

	private ProgramStartup startup() {
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(PROGRAM_ID);
		startup.setOrganizationId(team.getId());
		startup.setCreatedAt(Instant.now());
		return startup;
	}

	private ProgramMentor pool() {
		ProgramMentor membership = new ProgramMentor();
		membership.setMentorId(mentor.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		return membership;
	}

	private static Program program() {
		Program program = new Program();
		program.setId(PROGRAM_ID);
		program.setName("METU Stars 2026");
		return program;
	}

	private static Organization team() {
		Organization team = new Organization();
		team.setId(UUID.randomUUID());
		team.setName("Terra");
		return team;
	}

	private static AppUser user(String name, String email, UserRole role) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setEmail(email);
		user.setRole(role);
		return user;
	}
}
