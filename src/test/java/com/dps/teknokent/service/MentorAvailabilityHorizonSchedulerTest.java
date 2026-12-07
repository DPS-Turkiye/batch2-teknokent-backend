package com.dps.teknokent.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class MentorAvailabilityHorizonSchedulerTest {

	@Test
	void eachTickExtendsTheSlots() {
		MentorAvailabilityHorizonService horizonService = mock(MentorAvailabilityHorizonService.class);

		new MentorAvailabilityHorizonScheduler(horizonService).extendSlots();

		verify(horizonService).extendAll();
	}
}
