package com.dps.teknokent.service;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.MeetingRepository;

/**
 * The meetings that meet in one room and so share one link. A mentor's session has one row per team and per copied
 * mentor at the same start. A team's own meeting has no mentor, and two members importing the same event make two rows
 * of it, told from the team's other events at that start by the agenda.
 */
record SharedLink(UUID ownerId, Instant startsAt, boolean teamsOwn, @Nullable String agenda) {

	static SharedLink of(@Nullable UUID hostId, UUID organizationId, Instant startsAt, @Nullable String agenda) {
		return hostId != null
				? new SharedLink(hostId, startsAt, false, null)
				: new SharedLink(organizationId, startsAt, true, agenda);
	}

	static SharedLink of(Meeting meeting) {
		UUID mentorId = meeting.getMentor() == null ? null : meeting.getMentor().getId();
		return of(meeting.getCreatedBy() == null ? mentorId : meeting.getCreatedBy().getId(),
				meeting.getOrganization().getId(), meeting.getScheduledAt(), meeting.getAgenda());
	}

	List<Meeting> meetings(MeetingRepository meetingRepository) {
		if (!teamsOwn) {
			return meetingRepository.findSession(ownerId, startsAt);
		}
		return meetingRepository.findByOrganizationIdAndMentorIsNullAndScheduledAt(ownerId, startsAt).stream()
				.filter(meeting -> Objects.equals(agenda, meeting.getAgenda()))
				.toList();
	}
}
