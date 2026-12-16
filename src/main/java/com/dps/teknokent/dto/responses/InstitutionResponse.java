package com.dps.teknokent.dto.responses;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.InstitutionKind;

/**
 * A row of the admin's Kurumlar screen. {@code programCount} counts every program of the institution, archived ones
 * included: only an institution with none can be deleted, and never the default one.
 */
public record InstitutionResponse(
		UUID id,
		String name,
		InstitutionKind kind,
		@Nullable String logoPath,
		boolean isDefault,
		long programCount) {
}
