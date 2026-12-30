package com.dps.teknokent.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.notifications.reminders", name = "enabled", havingValue = "true", matchIfMissing = true)
public class NotificationReminderScheduler {

	private final NotificationReminderService reminderService;
	private final ProgramClashService programClashService;

	@Scheduled(fixedDelayString = "${app.notifications.reminders.interval-ms:60000}")
	public void sendDueReminders() {
		reminderService.sendDueReminders();
	}

	/** Not at once: a coordinator still editing a plan saves it several times. */
	@Scheduled(initialDelayString = "${app.notifications.program-clash.interval-ms:300000}", fixedDelayString = "${app.notifications.program-clash.interval-ms:300000}")
	public void notifyProgramClashes() {
		programClashService.notifyNewClashes();
	}
}
