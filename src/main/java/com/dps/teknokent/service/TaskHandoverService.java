package com.dps.teknokent.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

/**
 * The open tasks of someone who left a team are marked as theirs-but-left at once, then handed to the members who
 * stay: each task goes to whoever has the fewest open tasks, and the team lead wins a tie.
 */
@Slf4j
@Service
public class TaskHandoverService {

	static final List<ActionItemStatus> OPEN = List.of(ActionItemStatus.OPEN, ActionItemStatus.IN_PROGRESS);

	private final ActionItemRepository actionItemRepository;
	private final AppUserRepository appUserRepository;
	private final OrganizationRepository organizationRepository;
	private final NotificationService notificationService;
	private final ApplicationEventPublisher eventPublisher;
	private final TransactionTemplate writing;
	private final Executor background;

	public TaskHandoverService(ActionItemRepository actionItemRepository, AppUserRepository appUserRepository,
			OrganizationRepository organizationRepository, NotificationService notificationService,
			ApplicationEventPublisher eventPublisher, PlatformTransactionManager transactionManager,
			@Qualifier("aiTaskExecutor") Executor background) {
		this.actionItemRepository = actionItemRepository;
		this.appUserRepository = appUserRepository;
		this.organizationRepository = organizationRepository;
		this.notificationService = notificationService;
		this.eventPublisher = eventPublisher;
		this.writing = new TransactionTemplate(transactionManager);
		this.background = background;
	}

	/** Inside the leave's transaction: the to-do list shows the tasks as left right away. */
	public void markLeft(AppUser leaver, Organization organization) {
		Instant now = Instant.now();
		List<ActionItem> tasks = openTasks(organization.getId(), leaver.getId());
		for (ActionItem task : tasks) {
			task.setPreviousOwner(leaver);
			task.setOwnerLeftAt(now);
		}
		actionItemRepository.saveAll(tasks);
		if (!tasks.isEmpty()) {
			eventPublisher.publishEvent(new TeamMemberLeftEvent(organization.getId(), leaver.getId()));
		}
	}

	/**
	 * After commit and on a background thread, so a failure here never holds the leave's response or undoes it. The
	 * notifications mail people, which is the slow part.
	 */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	public void onMemberLeft(TeamMemberLeftEvent event) {
		background.execute(() -> handOver(event));
	}

	private void handOver(TeamMemberLeftEvent event) {
		try {
			writing.executeWithoutResult(status -> assign(event));
		} catch (RuntimeException failure) {
			log.warn("Task handover failed for team {}", event.organizationId(), failure);
		}
	}

	private void assign(TeamMemberLeftEvent event) {
		Team team = team(event);
		if (team == null) {
			return;
		}
		Map<UUID, Integer> load = new HashMap<>();
		for (ActionItem open : actionItemRepository.findByOrganizationIdAndStatusIn(event.organizationId(), OPEN)) {
			load.merge(open.getOwner().getId(), 1, Integer::sum);
		}
		Map<AppUser, Integer> handedTo = new LinkedHashMap<>();
		for (ActionItem task : team.tasks()) {
			AppUser owner = leastLoaded(team, load);
			task.setOwner(owner);
			load.merge(owner.getId(), 1, Integer::sum);
			handedTo.merge(owner, 1, Integer::sum);
		}
		actionItemRepository.saveAll(team.tasks());
		ActionItem first = team.tasks().get(0);
		String leaverName = first.getPreviousOwner() == null ? "" : first.getPreviousOwner().getFullName();
		handedTo.forEach((owner, count) -> notificationService.createAndMail(owner, NotificationCategory.TASK_ASSIGNED,
				Texts.get(owner, "notification.tasksHandedOver.title"),
				Texts.get(owner, "notification.tasksHandedOver.body", leaverName, count), "/startup/process"));
	}

	/** The member with the fewest open tasks; the lead on a tie, then the first by name. */
	private static AppUser leastLoaded(Team team, Map<UUID, Integer> load) {
		AppUser best = team.lead();
		int bestLoad = load.getOrDefault(best.getId(), 0);
		for (AppUser member : team.stay()) {
			int memberLoad = load.getOrDefault(member.getId(), 0);
			if (memberLoad < bestLoad) {
				best = member;
				bestLoad = memberLoad;
			}
		}
		return best;
	}

	/** The leaver's open tasks, the members who stay and who wins a tie; null if nothing to do. */
	private record Team(List<ActionItem> tasks, List<AppUser> stay, AppUser lead) {
	}

	private @Nullable Team team(TeamMemberLeftEvent event) {
		Organization organization = organizationRepository.findById(event.organizationId()).orElse(null);
		List<ActionItem> tasks = openTasks(event.organizationId(), event.leaverId());
		List<AppUser> stay = appUserRepository.findByOrganizationIdOrderByFullNameAsc(event.organizationId());
		if (organization == null || tasks.isEmpty() || stay.isEmpty()) {
			return null;
		}
		AppUser lead = Optional.ofNullable(organization.getFounder())
				.filter(founder -> stay.stream().anyMatch(member -> member.getId().equals(founder.getId())))
				.orElse(stay.get(0));
		return new Team(tasks, stay, lead);
	}

	private List<ActionItem> openTasks(UUID organizationId, UUID ownerId) {
		return actionItemRepository.findByOrganizationIdAndOwnerIdAndStatusIn(organizationId, ownerId, OPEN);
	}
}
