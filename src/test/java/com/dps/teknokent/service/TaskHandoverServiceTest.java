package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OrganizationRepository;

class TaskHandoverServiceTest {

	private static final UUID ORGANIZATION_ID = UUID.fromString("10000000-0000-0000-0000-000000000011");

	private final ActionItemRepository actionItemRepository = mock(ActionItemRepository.class);
	private final AppUserRepository appUserRepository = mock(AppUserRepository.class);
	private final OrganizationRepository organizationRepository = mock(OrganizationRepository.class);
	private final NotificationService notificationService = mock(NotificationService.class);
	private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
	private final AtomicInteger openTransactions = new AtomicInteger();
	private final PlatformTransactionManager transactionManager = new CountingTransactionManager();
	private final TaskHandoverService service = serviceWith(Runnable::run);

	private TaskHandoverService serviceWith(Executor background) {
		return new TaskHandoverService(actionItemRepository, appUserRepository, organizationRepository,
				notificationService, eventPublisher, transactionManager, background);
	}

	/** Counts the transactions open right now, to show that none is left open. */
	private final class CountingTransactionManager implements PlatformTransactionManager {
		@Override
		public TransactionStatus getTransaction(TransactionDefinition definition) {
			openTransactions.incrementAndGet();
			return new SimpleTransactionStatus();
		}

		@Override
		public void commit(TransactionStatus status) {
			openTransactions.decrementAndGet();
		}

		@Override
		public void rollback(TransactionStatus status) {
			openTransactions.decrementAndGet();
		}
	}

	private Organization startup;
	private AppUser leaver;
	private AppUser lead;
	private AppUser designer;
	private ActionItem pitch;
	private ActionItem mockups;

	@BeforeEach
	void setUp() {
		startup = new Organization();
		startup.setId(ORGANIZATION_ID);
		leaver = person("Deniz Yıldız", "Satış");
		lead = person("Ceren Aksoy", "CEO");
		designer = person("Ece Kurt", "Ürün tasarımcısı");
		startup.setFounder(lead);
		pitch = task("Yatırımcı sunumunu güncelle", "Ceren'e deniz@pazar.lab üzerinden gönder");
		mockups = task("Ödeme ekranı taslakları", null);
		when(organizationRepository.findById(ORGANIZATION_ID)).thenReturn(Optional.of(startup));
		when(actionItemRepository.findByOrganizationIdAndOwnerIdAndStatusIn(ORGANIZATION_ID, leaver.getId(),
				TaskHandoverService.OPEN)).thenReturn(List.of(pitch, mockups));
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(ORGANIZATION_ID))
				.thenReturn(List.of(lead, designer));
		when(actionItemRepository.findByOrganizationIdAndStatusIn(ORGANIZATION_ID, TaskHandoverService.OPEN))
				.thenReturn(List.of(pitch, mockups));
	}

	@Test
	void markLeft_keepsWhoHadTheTasksAndStartsTheHandover() {
		service.markLeft(leaver, startup);

		assertThat(pitch.getPreviousOwner()).isSameAs(leaver);
		assertThat(pitch.getOwnerLeftAt()).isNotNull();
		assertThat(pitch.getOwner()).isSameAs(leaver);
		verify(eventPublisher).publishEvent(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));
	}

	@Test
	void markLeft_withoutOpenTasksStartsNothing() {
		when(actionItemRepository.findByOrganizationIdAndOwnerIdAndStatusIn(ORGANIZATION_ID, leaver.getId(),
				TaskHandoverService.OPEN)).thenReturn(List.of());

		service.markLeft(leaver, startup);

		verify(eventPublisher, never()).publishEvent(any());
	}

	@Test
	void onMemberLeft_startsWithTheLeadAndThenEvensOutTheLoad() {
		service.markLeft(leaver, startup);

		service.onMemberLeft(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));

		assertThat(pitch.getOwner()).isSameAs(lead);
		assertThat(mockups.getOwner()).isSameAs(designer);
		assertThat(pitch.getPreviousOwner()).isSameAs(leaver);
		verify(notificationService, times(2)).createAndMail(any(AppUser.class), eq(NotificationCategory.TASK_ASSIGNED),
				anyString(), anyString(), eq("/startup/process"));
	}

	@Test
	void onMemberLeft_givesTasksToTheMemberWithTheFewestOpenTasks() {
		ActionItem first = task("Müşteri görüşmesi", null);
		first.setOwner(lead);
		ActionItem second = task("Rakip analizi", null);
		second.setOwner(lead);
		when(actionItemRepository.findByOrganizationIdAndStatusIn(ORGANIZATION_ID, TaskHandoverService.OPEN))
				.thenReturn(List.of(pitch, mockups, first, second));

		service.onMemberLeft(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));

		assertThat(pitch.getOwner()).isSameAs(designer);
		assertThat(mockups.getOwner()).isSameAs(designer);
	}

	@Test
	void onMemberLeft_givesTheLeadATieEvenWhenAnotherMemberComesFirstByName() {
		AppUser aylin = person("Aylin Acar", "Pazarlama");
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(ORGANIZATION_ID))
				.thenReturn(List.of(aylin, lead, designer));

		service.onMemberLeft(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));

		assertThat(pitch.getOwner()).isSameAs(lead);
		assertThat(mockups.getOwner()).isSameAs(aylin);
	}

	@Test
	void onMemberLeft_leavesTheTasksWhenNobodyIsLeft() {
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(ORGANIZATION_ID)).thenReturn(List.of());

		service.onMemberLeft(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));

		assertThat(pitch.getOwner()).isSameAs(leaver);
		verify(notificationService, never()).createAndMail(any(AppUser.class), any(), anyString(), anyString(),
				anyString());
	}

	@Test
	void onMemberLeft_runsOffTheLeavesThread() {
		List<Runnable> queued = new ArrayList<>();
		TaskHandoverService queuing = serviceWith(queued::add);

		queuing.onMemberLeft(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));

		assertThat(mockups.getOwner()).isSameAs(leaver);

		queued.forEach(Runnable::run);

		assertThat(mockups.getOwner()).isNotSameAs(leaver);
	}

	@Test
	void onMemberLeft_aFailureIsLoggedAndLeavesTheTasksWithTheLeaver() {
		when(appUserRepository.findByOrganizationIdOrderByFullNameAsc(ORGANIZATION_ID))
				.thenThrow(new IllegalStateException("database down"));

		service.onMemberLeft(new TeamMemberLeftEvent(ORGANIZATION_ID, leaver.getId()));

		assertThat(pitch.getOwner()).isSameAs(leaver);
		assertThat(openTransactions.get()).isZero();
	}

	private ActionItem task(String title, String description) {
		ActionItem task = new ActionItem();
		task.setId(UUID.randomUUID());
		task.setOrganization(startup);
		task.setOwner(leaver);
		task.setTitle(title);
		task.setDescription(description);
		task.setStatus(ActionItemStatus.OPEN);
		return task;
	}

	private static AppUser person(String name, String jobTitle) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setJobTitle(jobTitle);
		return user;
	}
}
