package com.dps.teknokent.dto.requests;

import java.util.UUID;

/**
 * One team of a mentor's session, named as in {@link CreateMeetingRequest}: one of the mentor's requests, a program
 * of theirs and one of its startups, or a startup they mentor.
 */
public record MeetingRecipient(UUID mentorshipRequestId, UUID programId, UUID organizationId) {
}
