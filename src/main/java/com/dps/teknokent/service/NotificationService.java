package com.dps.teknokent.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.dto.provider.PushMessage;
import com.dps.teknokent.dto.responses.NotificationResponse;
import com.dps.teknokent.dto.responses.NotificationUnreadCountResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.util.TextUtils;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class NotificationService {

	/** {@code notification.body} is VARCHAR(500): a longer text is cut short there, and its mail keeps all of it. */
	static final int BODY_MAX = 500;

	private final NotificationRepository notificationRepository;
	private final ApplicationEventPublisher eventPublisher;
	private final ActivityMailService activityMailService;

	@Transactional(readOnly = true)
	public List<NotificationResponse> list(UUID recipientId) {
		return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(recipientId).stream()
				.map(NotificationResponse::fromEntity)
				.toList();
	}

	@Transactional
	public NotificationResponse markRead(UUID recipientId, UUID notificationId) {
		Notification notification = requireOwned(recipientId, notificationId);
		if (notification.getReadAt() == null) {
			notification.setReadAt(Instant.now());
		}
		return NotificationResponse.fromEntity(notificationRepository.save(notification));
	}

	@Transactional(readOnly = true)
	public NotificationUnreadCountResponse unreadCount(UUID recipientId) {
		return new NotificationUnreadCountResponse(
				notificationRepository.countByRecipientIdAndReadAtIsNull(recipientId));
	}

	@Transactional
	public void markAllRead(UUID recipientId) {
		notificationRepository.markAllRead(recipientId, Instant.now());
	}

	@Transactional
	public void delete(UUID recipientId, UUID notificationId) {
		notificationRepository.delete(requireOwned(recipientId, notificationId));
	}

	@Transactional
	public Notification create(AppUser recipient, String title, String body, String href) {
		return create(recipient, NotificationCategory.GENERAL, title, body, href);
	}

	/** The notification, and the same text by e-mail when the activity mails are on and the reader wants e-mail. */
	@Transactional
	public Notification createAndMail(AppUser recipient, String title, String body, String href) {
		return createAndMail(recipient, NotificationCategory.GENERAL, title, body, href);
	}

	@Transactional
	public Notification createAndMail(AppUser recipient, NotificationCategory category, String title, String body,
			String href) {
		return createAndMail(recipient, category, title, body, href, null);
	}

	/** As above, with {@code mailText} in the mail instead of the notification's own text. */
	@Transactional
	public Notification createAndMail(AppUser recipient, NotificationCategory category, String title, String body,
			String href, @Nullable String mailText) {
		Notification notification = create(recipient, category, title, body, href);
		// A notification without a link still mails one, to the home page.
		String path = notification.getHref() == null ? "/" : notification.getHref();
		String text = mailText != null ? mailText : TextUtils.trim(body);
		activityMailService.send(recipient, category, "mail.notification", path, notification.getTitle(),
				text == null ? "" : text);
		return notification;
	}

	@Transactional
	public Notification create(AppUser recipient, NotificationCategory category, String title, String body,
			String href) {
		Notification notification = new Notification();
		notification.setId(UUID.randomUUID());
		notification.setRecipient(recipient);
		notification.setCategory(category);
		notification.setTitle(TextUtils.trim(title));
		notification.setBody(clip(TextUtils.trim(body)));
		notification.setHref(TextUtils.normalizeOptional(href));
		notificationRepository.save(notification);
		eventPublisher.publishEvent(new NotificationCreatedEvent(recipient.getId(), new PushMessage(
				notification.getId(),
				category,
				notification.getTitle(),
				notification.getBody(),
				notification.getHref())));
		return notification;
	}

	private static @Nullable String clip(@Nullable String text) {
		if (text == null || text.length() <= BODY_MAX) {
			return text;
		}
		int end = BODY_MAX - 1;
		if (Character.isHighSurrogate(text.charAt(end - 1))) {
			end--;
		}
		return text.substring(0, end) + "…";
	}

	private Notification requireOwned(UUID recipientId, UUID notificationId) {
		return notificationRepository.findByIdAndRecipientId(notificationId, recipientId)
				.orElseThrow(() -> new ResourceNotFoundException("Notification not found: " + notificationId));
	}
}
