package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.AppLanguage;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;

@ExtendWith(MockitoExtension.class)
class NotificationMailerTest {

	private static final String LINK = "https://menton.com.tr/mentor-profile?availability=edit";

	@Mock
	private MailService mailService;
	@Mock
	private NotificationPreferenceService preferences;

	@Test
	void theWeeklyAvailabilityMailShowsTheWeekAndOpensTheTimesWithAButton() {
		AppUser mentor = mentor(AppLanguage.TR);
		when(mailService.link("/mentor-profile?availability=edit")).thenReturn(LINK);

		new NotificationMailer(mailService, preferences).sendWithButton(mentor, NotificationCategory.MEETING_REMINDER,
				"mail.availabilityWeek.first", "/mentor-profile?availability=edit", "7 Aralık 2026", "13 Aralık 2026");

		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<BooleanSupplier> wanted = ArgumentCaptor.forClass(BooleanSupplier.class);
		verify(mailService).sendAfterCommit(eq("ali@tekno.test"), eq("menton: bu haftaki müsait saatleriniz"),
				body.capture(), html.capture(), wanted.capture(), eq(NotificationMailer.NOTIFICATION_SETTINGS_PATH));
		assertThat(body.getValue())
				.startsWith("Merhaba Ali Varol,\n\nYeni hafta başladı (7 Aralık 2026 – 13 Aralık 2026).")
				.contains("Müsait saatlerinizi açmak için:\n" + LINK + "\n")
				.contains("Bir şey yapmazsanız önceki saatleriniz geçerli kalır.")
				.contains("menton'da Bildirim tercihleri'nden");
		assertThat(html.getValue()).contains("<a href=\"" + LINK.replace("&", "&amp;") + "\"")
				.contains(">Müsait saatlerimi aç</a>")
				.doesNotContain(">" + LINK + "<");

		when(preferences.allowsEmail(mentor.getId(), NotificationCategory.MEETING_REMINDER)).thenReturn(false);
		assertThat(wanted.getValue().getAsBoolean()).isFalse();
	}

	@Test
	void theSecondMailIsInTheMentorsLanguage() {
		AppUser mentor = mentor(AppLanguage.EN);
		when(mailService.link(anyString())).thenReturn(LINK);

		new NotificationMailer(mailService, preferences).sendWithButton(mentor, NotificationCategory.MEETING_REMINDER,
				"mail.availabilityWeek.second", "/mentor-profile?availability=edit", "7 December 2026",
				"13 December 2026");

		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendAfterCommit(eq("ali@tekno.test"),
				eq("menton: reminder – your available times this week"), body.capture(), html.capture(),
				any(), eq(NotificationMailer.NOTIFICATION_SETTINGS_PATH));
		assertThat(body.getValue()).contains(
				"Updating is optional: if you change nothing, last week's times carry over to this week.");
		assertThat(html.getValue()).contains("(7 December 2026 – 13 December 2026)")
				.contains(">Open my available times</a>");
	}

	// A mail with no button is plain text, and still names the page where it can be turned off.
	@Test
	void aMailWithoutAButtonIsPlainTextAndPointsAtTheNotificationSettings() {
		AppUser mentor = mentor(AppLanguage.TR);
		when(mailService.link(anyString())).thenReturn(LINK);

		new NotificationMailer(mailService, preferences).send(mentor, NotificationCategory.MEETING_REMINDER,
				"mail.availabilityWeek.first", "/mentor-profile?availability=edit", "7 Aralık 2026", "13 Aralık 2026");

		verify(mailService).sendAfterCommit(eq("ali@tekno.test"), anyString(), anyString(), isNull(), any(),
				eq("/settings/notifications"));
	}

	@Test
	void mailsNoAccountThatIsNotApproved() {
		AppUser mentor = mentor(AppLanguage.TR);
		mentor.setStatus(UserAccountStatus.PENDING);

		new NotificationMailer(mailService, preferences).sendWithButton(mentor, NotificationCategory.MEETING_REMINDER,
				"mail.availabilityWeek.first", "/mentor-profile?availability=edit", "a", "b");

		verifyNoInteractions(mailService, preferences);
	}

	private static AppUser mentor(AppLanguage language) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName("Ali Varol");
		user.setEmail("ali@tekno.test");
		user.setRole(UserRole.MENTOR);
		user.setPreferredLanguage(language);
		return user;
	}
}
