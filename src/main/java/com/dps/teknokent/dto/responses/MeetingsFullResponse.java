package com.dps.teknokent.dto.responses;

import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingCapPeriod;

/**
 * A mentor whose current week or month already holds as many meetings as their cap.
 *
 * @param firstOpen the first day a startup can meet them again: the day of their first open time in a period with
 *                  room, else the first day of such a period; null when none is in sight
 */
public record MeetingsFullResponse(MeetingCapPeriod period, @Nullable LocalDate firstOpen) {
}
