package com.dps.teknokent.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * Extends the mentors' slots a few times a day. A run that adds nothing is a handful of queries per rule, and running
 * often means a restart or a missed run never leaves a gap.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.availability.horizon", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MentorAvailabilityHorizonScheduler {

	private final MentorAvailabilityHorizonService horizonService;

	@Scheduled(initialDelayString = "${app.availability.horizon.initial-delay-ms:300000}", fixedDelayString = "${app.availability.horizon.interval-ms:21600000}")
	public void extendSlots() {
		horizonService.extendAll();
	}
}
