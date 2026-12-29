package com.dps.teknokent.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class NotificationReminderSchedulerTest {

	@Test
	void eachTickSendsTheDueReminders() {
		NotificationReminderService reminderService = mock(NotificationReminderService.class);

		new NotificationReminderScheduler(reminderService, mock(ProgramClashService.class)).sendDueReminders();

		verify(reminderService).sendDueReminders();
	}

	@Test
	void comparesTheProgramsOnItsOwnSchedule() {
		ProgramClashService clashService = mock(ProgramClashService.class);

		new NotificationReminderScheduler(mock(NotificationReminderService.class), clashService)
				.notifyProgramClashes();

		verify(clashService).notifyNewClashes();
	}
}
