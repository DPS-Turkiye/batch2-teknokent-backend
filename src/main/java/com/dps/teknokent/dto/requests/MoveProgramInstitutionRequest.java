package com.dps.teknokent.dto.requests;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/** An admin moves a program to another institution. */
public record MoveProgramInstitutionRequest(UUID actorId, @NotNull UUID institutionId) {
}
