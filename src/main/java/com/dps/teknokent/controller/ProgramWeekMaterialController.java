package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.dps.teknokent.dto.responses.ProgramWeekMaterialResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.ProgramWeekMaterialService;
import com.dps.teknokent.util.Downloads;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/** Eğitim materyalleri: the files of each week of a program's plan, for its coordinators and its participants. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Program week materials")
public class ProgramWeekMaterialController {

	private static final String COORDINATOR_PATH = "/api/coordinator/programs/{programId}/weeks";
	private static final String PARTICIPANT_PATH = "/api/programs/mine/weeks/materials";

	private final ProgramWeekMaterialService programWeekMaterialService;

	@GetMapping(COORDINATOR_PATH + "/materials")
	public List<ProgramWeekMaterialResponse> ofProgram(@PathVariable UUID programId) {
		return programWeekMaterialService.ofProgram(CurrentActor.resolve(null), programId);
	}

	@PostMapping(value = COORDINATOR_PATH + "/{week}/materials", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	public ProgramWeekMaterialResponse upload(@PathVariable UUID programId, @PathVariable int week,
			@RequestPart("file") MultipartFile file) {
		return programWeekMaterialService.upload(CurrentActor.resolve(null), programId, week, file);
	}

	@DeleteMapping(COORDINATOR_PATH + "/{week}/materials/{materialId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable UUID programId, @PathVariable int week, @PathVariable UUID materialId) {
		programWeekMaterialService.delete(CurrentActor.resolve(null), programId, week, materialId);
	}

	@GetMapping(COORDINATOR_PATH + "/materials/{materialId}/content")
	public ResponseEntity<byte[]> coordinatorContent(@PathVariable UUID programId, @PathVariable UUID materialId) {
		ProgramWeekMaterialService.MaterialContent content = programWeekMaterialService
				.coordinatorContent(CurrentActor.resolve(null), programId, materialId);
		return Downloads.attachment(content.bytes(), content.filename(), content.contentType());
	}

	/** {@code programId} picks one of the caller's programs; a mentee's chosen program is used when it is left out. */
	@GetMapping(PARTICIPANT_PATH)
	public List<ProgramWeekMaterialResponse> forParticipant(@RequestParam(required = false) UUID programId) {
		return programWeekMaterialService.forParticipant(CurrentActor.resolve(null), programId);
	}

	@GetMapping(PARTICIPANT_PATH + "/{materialId}/content")
	public ResponseEntity<byte[]> participantContent(@PathVariable UUID materialId,
			@RequestParam(required = false) UUID programId) {
		ProgramWeekMaterialService.MaterialContent content = programWeekMaterialService
				.participantContent(CurrentActor.resolve(null), programId, materialId);
		return Downloads.attachment(content.bytes(), content.filename(), content.contentType());
	}
}
