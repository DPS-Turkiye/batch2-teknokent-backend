package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Gives every upcoming online meeting without a link a Google Meet link. It looks for such meetings instead of being
 * called where they are made, because they are made in many places, and a failed try is simply found again later.
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "app.google-meet", name = "enabled", havingValue = "true")
public class MeetLinkService {

	/** Time for a meeting just made to settle: accepting a request saves it first and its details right after. */
	static final Duration GRACE = Duration.ofMinutes(1);
	/** After a failure Google is left alone this long. */
	static final Duration RETRY_AFTER = Duration.ofMinutes(10);
	// Few at a time: the scheduled jobs share one thread, and Google may answer slowly.
	private static final int BATCH = 10;
	/**
	 * Google allows an account 10 new rooms a minute, and one refusal stops every link for {@link #RETRY_AFTER}. At two
	 * runs a minute this stays below it, also when a calendar import brings hundreds of events.
	 */
	static final int NEW_ROOMS_PER_RUN = 3;

	private final MeetingRepository meetingRepository;
	private final GoogleMeetClient googleMeetClient;
	private final Clock clock;
	private Instant notBefore = Instant.MIN;

	@Autowired
	public MeetLinkService(MeetingRepository meetingRepository, GoogleMeetClient googleMeetClient) {
		this(meetingRepository, googleMeetClient, Clock.systemUTC());
	}

	MeetLinkService(MeetingRepository meetingRepository, GoogleMeetClient googleMeetClient, Clock clock) {
		this.meetingRepository = meetingRepository;
		this.googleMeetClient = googleMeetClient;
		this.clock = clock;
	}

	/** Called by one scheduler only; no transaction is open while Google is asked. */
	public void createMissingLinks() {
		Instant now = clock.instant();
		if (now.isBefore(notBefore)) {
			return;
		}
		Map<SharedLink, List<UUID>> rooms = new LinkedHashMap<>();
		for (MeetingRepository.MissingLink meeting : meetingRepository.findUpcomingWithoutLink(
				now, now.minus(GRACE), Limit.of(BATCH))) {
			rooms.computeIfAbsent(SharedLink.of(meeting.getHostId(), meeting.getOrganizationId(),
					meeting.getScheduledAt(), meeting.getAgenda()), room -> new ArrayList<>()).add(meeting.getId());
		}
		int made = 0;
		for (Map.Entry<SharedLink, List<UUID>> entry : rooms.entrySet()) {
			try {
				String link = existingLink(entry.getKey());
				if (link == null) {
					if (made == NEW_ROOMS_PER_RUN) {
						return;
					}
					link = googleMeetClient.createMeeting();
					made++;
				}
				meetingRepository.setMissingLink(entry.getValue(), link, now);
			} catch (RuntimeException failure) {
				// Google's message names the status and reason, never the key or the token.
				log.warn("Google Meet link could not be created; next try after {}", RETRY_AFTER, failure);
				notBefore = now.plus(RETRY_AFTER);
				return;
			}
		}
	}

	private @Nullable String existingLink(SharedLink room) {
		return room.meetings(meetingRepository).stream()
				.filter(meeting -> !meeting.didNotTakePlace())
				.map(Meeting::getMeetLink)
				.filter(existing -> existing != null && !existing.isBlank())
				.findFirst()
				.orElse(null);
	}
}
