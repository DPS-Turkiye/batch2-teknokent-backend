package com.dps.teknokent.dto.responses;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingCapPeriod;

/**
 * A mentor's own meeting cap: at most {@code limit} meetings each {@code period}, both null for no cap.
 *
 * @param used the meetings the current period already holds, counted as the cap counts them; 0 without a cap
 */
public record MentorMeetingCapResponse(@Nullable Integer limit, @Nullable MeetingCapPeriod period, int used) {
}
