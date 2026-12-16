package com.dps.teknokent.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

import com.dps.teknokent.service.InstitutionService;
import com.dps.teknokent.util.Downloads;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * An institution's logo, without sign-in: mail programs fetch it, and program pages show it. Only the logo; the
 * {@code v} parameter the links carry is the file's id, there to change the address when the logo changes. A cache
 * that already holds this logo gets 304 and no bytes.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Institution logos")
public class InstitutionLogoController {

	private final InstitutionService institutionService;

	@GetMapping("/api/public/institutions/{id}/logo")
	public @Nullable ResponseEntity<byte[]> logo(@PathVariable UUID id, WebRequest request) {
		InstitutionService.Logo logo = institutionService.logo(id);
		if (request.checkNotModified(logo.version())) {
			return null;
		}
		return Downloads.publicImage(logo.bytes(), logo.contentType(), logo.version());
	}
}
