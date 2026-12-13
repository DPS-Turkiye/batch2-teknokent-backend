package com.dps.teknokent.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** The mails about mentors' new hours; off until a deployment turns them on. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.mail.new-hours", name = "enabled", havingValue = "true")
public class MentorHoursMailScheduler {

	private final MentorHoursMailService hoursMailService;

	@Scheduled(fixedDelayString = "${app.mail.new-hours.interval-ms:60000}")
	public void sendDueMails() {
		hoursMailService.sendDueMails();
	}
}
