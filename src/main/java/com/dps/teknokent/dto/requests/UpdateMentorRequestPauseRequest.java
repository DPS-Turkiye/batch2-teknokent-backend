package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.NotNull;

/** Turns a mentor's new requests off ({@code paused}) or back on. */
public record UpdateMentorRequestPauseRequest(@NotNull Boolean paused) {
}
