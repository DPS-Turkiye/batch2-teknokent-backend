package com.dps.teknokent.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.service.InstitutionService;
import com.dps.teknokent.util.Downloads;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * An institution's logo, without sign-in: mail programs fetch it, and program pages show it. Only the logo; the
 * {@code v} parameter the links carry is the file's id, there to change the address when the logo changes.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Institution logos")
public class InstitutionLogoController {

	private final InstitutionService institutionService;

	@GetMapping("/api/public/institutions/{id}/logo")
	public ResponseEntity<byte[]> logo(@PathVariable UUID id) {
		InstitutionService.Logo logo = institutionService.logo(id);
		return Downloads.publicImage(logo.bytes(), logo.contentType());
	}
}
