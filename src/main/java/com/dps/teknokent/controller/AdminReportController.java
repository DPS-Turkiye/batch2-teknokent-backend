package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.CreateAdminReportRequest;
import com.dps.teknokent.dto.responses.AdminReportResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.AdminReportService;
import com.dps.teknokent.util.Downloads;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/admin/reports")
@RequiredArgsConstructor
@Tag(name = "Admin reports")
public class AdminReportController {

	private final AdminReportService adminReportService;

	@GetMapping
	public List<AdminReportResponse> list(@RequestParam(required = false) UUID actorId) {
		return adminReportService.list(CurrentActor.resolve(actorId));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public AdminReportResponse create(@Valid @RequestBody CreateAdminReportRequest request) {
		return adminReportService.create(CurrentActor.resolve(request.actorId()), request);
	}

	@GetMapping("/{id}/pdf")
	public ResponseEntity<byte[]> pdf(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		AdminReportService.ReportFile file = adminReportService.pdf(CurrentActor.resolve(actorId), id);
		return Downloads.attachment(file.bytes(), file.filename(), file.contentType());
	}

	@GetMapping("/{id}/xlsx")
	public ResponseEntity<byte[]> xlsx(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		AdminReportService.ReportFile file = adminReportService.xlsx(CurrentActor.resolve(actorId), id);
		return Downloads.attachment(file.bytes(), file.filename(), file.contentType());
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		adminReportService.delete(CurrentActor.resolve(actorId), id);
	}
}
