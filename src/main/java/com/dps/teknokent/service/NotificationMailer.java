package com.dps.teknokent.service;

import java.util.Arrays;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.util.EmailHtml;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** The e-mail next to an in-app notification, for a reader who has not switched it off. */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationMailer {

	/** The app page with the e-mail switches, where an "unsubscribe" link in a mail program leads. */
	static final String NOTIFICATION_SETTINGS_PATH = "/settings/notifications";

	private final MailService mailService;
	private final NotificationPreferenceService notificationPreferenceService;

	/**
	 * Sends {@code key}'s subject and body in the reader's language once the action commits. The texts get the
	 * reader's name, the link and then {@code args}. A failure is logged: a mail never fails the action it tells about.
	 */
	public void send(AppUser reader, NotificationCategory category, String key, String path, Object... args) {
		send(reader, category, key, path, false, args);
	}

	/**
	 * As {@link #send}, and the HTML part shows the link, on a line of its own in {@code key.body}, as a button
	 * reading {@code key.button}.
	 */
	public void sendWithButton(AppUser reader, NotificationCategory category, String key, String path,
			Object... args) {
		send(reader, category, key, path, true, args);
	}

	private void send(AppUser reader, NotificationCategory category, String key, String path, boolean button,
			Object... args) {
		// Only an approved account can open the link, and a deleted one's address is a placeholder that bounces.
		if (reader.getStatus() != UserAccountStatus.APPROVED) {
			return;
		}
		try {
			UUID readerId = reader.getId();
			String link = mailService.link(path);
			Object[] shown = Stream.concat(Stream.of(reader.getFullName(), link), Arrays.stream(args)).toArray();
			String subject = Texts.get(reader, key + ".subject", shown);
			String body = Texts.get(reader, key + ".body", shown);
			BooleanSupplier wanted = () -> notificationPreferenceService.allowsEmail(readerId, category);
			String html = button
					? EmailHtml.textWithButton(body, link, Texts.get(reader, key + ".button", shown))
					: null;
			mailService.sendAfterCommit(reader.getEmail(), subject, body, html, wanted,
					NOTIFICATION_SETTINGS_PATH);
		} catch (RuntimeException failure) {
			log.warn("Mail {} for user {} could not be prepared", key, reader.getId(), failure);
		}
	}
}
