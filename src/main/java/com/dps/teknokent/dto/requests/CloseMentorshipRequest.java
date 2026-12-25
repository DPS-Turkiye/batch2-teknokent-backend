package com.dps.teknokent.dto.requests;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why staff close a request. As long as a meeting's cancel note, which it becomes when the meeting goes too. */
public record CloseMentorshipRequest(@NotBlank @Size(max = 500) String reason) {
}
