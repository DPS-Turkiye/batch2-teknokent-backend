package com.dps.teknokent.dto.requests;

import java.util.UUID;

import com.dps.teknokent.domain.InstitutionKind;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Adds or edits an institution on the admin's Kurumlar screen; the logo has its own upload. */
public record InstitutionRequest(
		UUID actorId,
		@NotBlank @Size(max = 120) String name,
		@NotNull InstitutionKind kind) {
}
