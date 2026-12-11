package com.dps.teknokent.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class MentorHoursMailSchedulerTest {

	@Test
	void eachTickSendsTheDueMails() {
		MentorHoursMailService hoursMailService = mock(MentorHoursMailService.class);

		new MentorHoursMailScheduler(hoursMailService).sendDueMails();

		verify(hoursMailService).sendDueMails();
	}
}
