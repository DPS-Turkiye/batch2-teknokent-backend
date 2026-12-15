package com.dps.teknokent.dto.responses;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.InstitutionKind;

/**
 * The institution a program runs for, as program screens show it. {@code logoPath} is the backend path of the logo,
 * readable without sign-in (null: no logo). {@code isDefault}: ODTÜ Teknokent, whose programs keep their original look.
 */
public record ProgramInstitutionResponse(
		UUID id,
		String name,
		InstitutionKind kind,
		@Nullable String logoPath,
		boolean isDefault) {
}
