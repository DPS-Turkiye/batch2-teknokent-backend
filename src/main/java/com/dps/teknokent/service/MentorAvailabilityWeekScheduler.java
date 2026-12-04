package com.dps.teknokent.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** The Monday availability mails; off until a deployment turns them on. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.mail.availability-week", name = "enabled", havingValue = "true")
public class MentorAvailabilityWeekScheduler {

	private final MentorAvailabilityWeekService weekService;

	@Scheduled(fixedDelayString = "${app.mail.availability-week.interval-ms:300000}")
	public void sendDueMails() {
		weekService.sendDueMails();
	}
}
