package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.CoordinatorConversation;
import com.dps.teknokent.entity.CoordinatorMessage;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.CoordinatorConversationRepository;
import com.dps.teknokent.repository.CoordinatorMessageRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.ProgramCoordination;

import lombok.extern.slf4j.Slf4j;

/**
 * Mails a person about messages written to them that are still unread a quarter of an hour later: a mentor's messages
 * to the requester, and the messages between a program's coordinators and a mentor or team. The mentor's own unread
 * messages are mailed by {@link RequestFollowUpService}. Each side is mailed once per batch of new messages.
 */
@Slf4j
@Service
public class MessageMailService {

	private final MentorshipRequestRepository requestRepository;
	private final CoordinatorConversationRepository conversationRepository;
	private final CoordinatorMessageRepository messageRepository;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final AppUserRepository appUserRepository;
	private final ActivityMailService activityMailService;
	private final TransactionTemplate reading;
	private final TransactionTemplate writing;
	private final Clock clock;

	@Autowired
	public MessageMailService(MentorshipRequestRepository requestRepository,
			CoordinatorConversationRepository conversationRepository, CoordinatorMessageRepository messageRepository,
			ProgramRepository programRepository, ProgramCoordinatorRepository programCoordinatorRepository,
			AppUserRepository appUserRepository, ActivityMailService activityMailService,
			PlatformTransactionManager transactionManager) {
		this(requestRepository, conversationRepository, messageRepository, programRepository,
				programCoordinatorRepository, appUserRepository, activityMailService, transactionManager,
				Clock.systemUTC());
	}

	MessageMailService(MentorshipRequestRepository requestRepository,
			CoordinatorConversationRepository conversationRepository, CoordinatorMessageRepository messageRepository,
			ProgramRepository programRepository, ProgramCoordinatorRepository programCoordinatorRepository,
			AppUserRepository appUserRepository, ActivityMailService activityMailService,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.requestRepository = requestRepository;
		this.conversationRepository = conversationRepository;
		this.messageRepository = messageRepository;
		this.programRepository = programRepository;
		this.programCoordinatorRepository = programCoordinatorRepository;
		this.appUserRepository = appUserRepository;
		this.activityMailService = activityMailService;
		this.reading = new TransactionTemplate(transactionManager);
		this.reading.setReadOnly(true);
		this.writing = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	public void mailUnreadMessages() {
		// The database keeps microseconds; a finer time would not equal what it gives back.
		Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		mailRequesters(now);
		mailConversations(now);
	}

	void mailRequesters(Instant now) {
		Instant since = now.minus(RequestFollowUpService.UNREAD_MESSAGE_WINDOW);
		Instant until = now.minus(RequestFollowUpService.UNREAD_MESSAGE_DELAY);
		List<UUID> requestIds = reading.execute(status -> requestRepository.findIdsWithMessagesUnreadByMentee(
				RequestFollowUpService.OPEN_CONVERSATIONS, since, until));
		// A mentor and a requester have one chat over all their requests, so it is mailed once.
		Set<List<UUID>> mailedChats = new HashSet<>();
		for (UUID requestId : requestIds == null ? List.<UUID>of() : requestIds) {
			attempt("Mentor message mail", requestId, () -> {
				// Marked up to "until", not "now": a message written in the last quarter of an hour is still mailed
				// later.
				if (requestRepository.claimUnreadMenteeMessageMail(requestId, since, until, until) == 0) {
					return;
				}
				requestRepository.findById(requestId)
						.filter(request -> mailedChats.add(RequestFollowUpService.chatOf(request)))
						.ifPresent(request -> activityMailService.send(
								request.getRequester(),
								NotificationCategory.MESSAGE,
								"mail.unreadMessage",
								MentorshipRequestService.MENTEE_CHAT_PATH + request.getId(),
								request.getMentor().getFullName()));
			});
		}
	}

	void mailConversations(Instant now) {
		Instant since = now.minus(RequestFollowUpService.UNREAD_MESSAGE_WINDOW);
		List<UUID> conversationIds = reading
				.execute(status -> conversationRepository.findIdsWithUnmailedMessages(since));
		for (UUID conversationId : conversationIds == null ? List.<UUID>of() : conversationIds) {
			attempt("Coordinator message mail", conversationId, () -> mailConversation(conversationId, since, now));
		}
	}

	private void mailConversation(UUID conversationId, Instant since, Instant now) {
		CoordinatorConversation conversation = conversationRepository.findById(conversationId).orElse(null);
		if (conversation == null) {
			return;
		}
		Instant until = now.minus(RequestFollowUpService.UNREAD_MESSAGE_DELAY);
		// A message without a sender (a deleted account) has nobody to name and is not mailed.
		List<CoordinatorMessage> fresh = messageRepository
				.findByConversationIdAndCreatedAtAfterOrderByCreatedAtAsc(conversationId, since).stream()
				.filter(message -> message.getSenderId() != null && !message.getCreatedAt().isAfter(until))
				.toList();
		if (fresh.isEmpty()) {
			return;
		}
		Map<UUID, AppUser> senders = appUserRepository
				.findAllById(fresh.stream().map(CoordinatorMessage::getSenderId).collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
		List<CoordinatorMessage> due = fresh.stream().filter(message -> senders.containsKey(message.getSenderId()))
				.toList();
		// The same rule as the conversation's own: an admin or coordinator writes for the coordinators' side.
		Predicate<CoordinatorMessage> fromCoordinators = message -> {
			AppUser sender = senders.get(message.getSenderId());
			return sender != null && (sender.has(UserRole.ADMIN) || sender.has(UserRole.COORDINATOR));
		};

		Optional<CoordinatorMessage> forCoordinators = newestUnread(due.stream().filter(fromCoordinators.negate())
				.toList(), conversation.getCoordinatorReadAt(), conversation.getCoordinatorMailedAt());
		Optional<CoordinatorMessage> forCounterpart = newestUnread(due.stream().filter(fromCoordinators).toList(),
				conversation.getCounterpartReadAt(), conversation.getCounterpartMailedAt());

		// Marked up to "until", not "now": a message written in the last quarter of an hour is still mailed later.
		forCoordinators.ifPresent(message -> {
			if (conversationRepository.claimCoordinatorMail(conversationId, message.getCreatedAt(), until) == 1) {
				List<AppUser> coordinators = programRepository.findById(conversation.getProgramId())
						.map(program -> ProgramCoordination.runners(program, programCoordinatorRepository,
								appUserRepository))
						.orElse(List.of());
				mailAll(coordinators, Objects.requireNonNull(senders.get(message.getSenderId())),
						"/coordinator/messages?conversation="
								+ conversationId);
			}
		});
		forCounterpart.ifPresent(message -> {
			if (conversationRepository.claimCounterpartMail(conversationId, message.getCreatedAt(), until) == 1) {
				String path = (conversation.getMentorId() != null ? "/mentor-dashboard/messages" : "/messages")
						+ "?conversation=" + conversationId;
				mailAll(counterpart(conversation), Objects.requireNonNull(senders.get(message.getSenderId())), path);
			}
		});
	}

	/** The mentor of a mentor thread, or every member of the team, as the in-app notification reaches them. */
	private List<AppUser> counterpart(CoordinatorConversation conversation) {
		if (conversation.getMentorId() != null) {
			return appUserRepository.findById(conversation.getMentorId()).map(List::of).orElse(List.of());
		}
		if (conversation.getOrganizationId() == null) {
			return List.of();
		}
		return appUserRepository.findByOrganizationIdOrderByFullNameAsc(conversation.getOrganizationId());
	}

	private static Optional<CoordinatorMessage> newestUnread(List<CoordinatorMessage> messages, Instant readAt,
			Instant mailedAt) {
		return messages.stream()
				.filter(message -> readAt == null || message.getCreatedAt().isAfter(readAt))
				.filter(message -> mailedAt == null || message.getCreatedAt().isAfter(mailedAt))
				.reduce((first, second) -> second);
	}

	/** One read mark per side, as in the app: once anyone on that side opened the thread, nobody there is mailed. */
	private void mailAll(List<AppUser> readers, AppUser sender, String path) {
		for (AppUser reader : readers) {
			if (!reader.getId().equals(sender.getId())) {
				activityMailService.send(reader, NotificationCategory.MESSAGE, "mail.unreadMessage", path,
						sender.getFullName());
			}
		}
	}

	private void attempt(String what, UUID id, Runnable action) {
		try {
			writing.executeWithoutResult(status -> action.run());
		} catch (RuntimeException failure) {
			log.warn("{} failed for {}", what, id, failure);
		}
	}
}
