package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.dps.teknokent.dto.requests.InstitutionRequest;
import com.dps.teknokent.dto.requests.MoveProgramInstitutionRequest;
import com.dps.teknokent.dto.responses.InstitutionResponse;
import com.dps.teknokent.dto.responses.ProgramInstitutionResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.InstitutionService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** The admin's Kurumlar screen, and moving a program to another institution. */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(name = "Admin institutions")
public class AdminInstitutionController {

	private final InstitutionService institutionService;

	@GetMapping("/institutions")
	public List<InstitutionResponse> list(@RequestParam(required = false) UUID actorId) {
		return institutionService.list(CurrentActor.resolve(actorId));
	}

	@PostMapping("/institutions")
	@ResponseStatus(HttpStatus.CREATED)
	public InstitutionResponse create(@Valid @RequestBody InstitutionRequest request) {
		return institutionService.create(CurrentActor.resolve(request.actorId()), request);
	}

	@PutMapping("/institutions/{id}")
	public InstitutionResponse update(@PathVariable UUID id, @Valid @RequestBody InstitutionRequest request) {
		return institutionService.update(CurrentActor.resolve(request.actorId()), id, request);
	}

	@DeleteMapping("/institutions/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		institutionService.delete(CurrentActor.resolve(actorId), id);
	}

	@PostMapping(value = "/institutions/{id}/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public InstitutionResponse uploadLogo(@PathVariable UUID id, @RequestPart("file") MultipartFile file) {
		return institutionService.uploadLogo(CurrentActor.resolve(null), id, file);
	}

	@DeleteMapping("/institutions/{id}/logo")
	public InstitutionResponse removeLogo(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		return institutionService.removeLogo(CurrentActor.resolve(actorId), id);
	}

	@PutMapping("/programs/{programId}/institution")
	public ProgramInstitutionResponse moveProgram(
			@PathVariable UUID programId,
			@Valid @RequestBody MoveProgramInstitutionRequest request) {
		return institutionService.moveProgram(CurrentActor.resolve(request.actorId()), programId,
				request.institutionId());
	}
}
