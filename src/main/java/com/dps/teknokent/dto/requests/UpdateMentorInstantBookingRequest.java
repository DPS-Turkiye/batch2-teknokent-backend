package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.NotNull;

/** Turns a mentor's instant booking on ({@code enabled}) or off. */
public record UpdateMentorInstantBookingRequest(@NotNull Boolean enabled) {
}
