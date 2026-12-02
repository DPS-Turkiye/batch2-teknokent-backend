package com.dps.teknokent.dto.responses;

/** What removing a meeting would take off the calendars, for the caller who asks: their own share of the session. */
public record MeetingRemovalResponse(int meetingCount, int teamCount, int mentorCount) {
}
