package com.dps.teknokent.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class MentorAvailabilityWeekSchedulerTest {

	@Test
	void eachTickSendsTheDueAvailabilityMails() {
		MentorAvailabilityWeekService weekService = mock(MentorAvailabilityWeekService.class);

		new MentorAvailabilityWeekScheduler(weekService).sendDueMails();

		verify(weekService).sendDueMails();
	}
}
