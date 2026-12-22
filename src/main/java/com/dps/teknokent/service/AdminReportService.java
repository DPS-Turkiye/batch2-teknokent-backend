package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.dto.requests.CreateAdminReportRequest;
import com.dps.teknokent.dto.responses.AdminReportResponse;
import com.dps.teknokent.entity.AdminReport;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AdminReportRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.TextUtils;

import lombok.RequiredArgsConstructor;

/**
 * Raporlama → official reports: an admin makes one for chosen programs and a period, and every admin can list, open
 * and delete them. The PDF and the Excel file are written once, at creation, and kept in S3 until the report is
 * deleted, so a report reads the same later even after the data behind it has changed.
 */
@Service
@RequiredArgsConstructor
public class AdminReportService {

	static final String PDF = "application/pdf";
	static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
	private static final String KEY_PREFIX = "admin-reports/";
	private static final LocalDate FIRST_DAY = LocalDate.of(2000, 1, 1);
	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final DomainLookupService domainLookupService;
	private final ProgramRepository programRepository;
	private final AdminReportRepository adminReportRepository;
	private final AdminReportBuilder adminReportBuilder;
	private final ObjectStorage objectStorage;
	private final StoredObjectCleanup storedObjectCleanup;

	/** One of a report's two files, as the download endpoint sends it. */
	@SuppressWarnings("ArrayRecordComponent") // Carries a file's bytes to the controller; never compared or hashed.
	public record ReportFile(String filename, String contentType, byte[] bytes) {
	}

	@Transactional(readOnly = true)
	public List<AdminReportResponse> list(UUID actorId) {
		requireAdmin(actorId);
		return adminReportRepository.findAllByOrderByCreatedAtDesc().stream().map(AdminReportService::toResponse)
				.toList();
	}

	@Transactional
	public AdminReportResponse create(UUID actorId, CreateAdminReportRequest request) {
		AppUser admin = requireAdmin(actorId);
		if (request.to().isBefore(request.from())) {
			throw new InvalidRequestException("The report cannot end before it starts.");
		}
		// A report has a row per month, and days this far out are typos.
		if (request.from().isBefore(FIRST_DAY)
				|| request.to().isAfter(LocalDate.now(MeetingSlotTimes.APP_ZONE).plusYears(1))) {
			throw new InvalidRequestException("The report days must be between 2000 and a year from today.");
		}
		Set<UUID> ids = new LinkedHashSet<>(request.programIds());
		List<Program> programs = programRepository.findAllById(ids).stream()
				.sorted(Comparator.comparing(Program::getName, TURKISH))
				.toList();
		if (programs.size() != ids.size()) {
			throw new ResourceNotFoundException("Program not found.");
		}
		if (!objectStorage.isConfigured()) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "File storage is unavailable.");
		}
		String note = TextUtils.normalizeOptional(request.note());
		AdminReportContent content = adminReportBuilder.build(actorId, new AdminReportBuilder.Request(programs,
				request.from(), request.to(), note, request.includeScores(), request.includeComments()), Instant.now());

		UUID id = UUID.randomUUID();
		AdminReport report = new AdminReport();
		report.setId(id);
		report.setProgramNames(String.join(", ", programs.stream().map(Program::getName).toList()));
		report.setPeriodFrom(request.from());
		report.setPeriodTo(request.to());
		report.setNote(note);
		report.setIncludeScores(request.includeScores());
		report.setIncludeComments(request.includeComments());
		report.setPdfKey(KEY_PREFIX + id + "/rapor.pdf");
		report.setXlsxKey(KEY_PREFIX + id + "/rapor.xlsx");
		report.setCreatedBy(admin);
		report.setCreatedAt(Instant.now());
		store(report.getPdfKey(), AdminReportPdf.write(content), PDF);
		store(report.getXlsxKey(), AdminReportWorkbook.write(content), XLSX);
		return toResponse(adminReportRepository.save(report));
	}

	@Transactional(readOnly = true)
	public ReportFile pdf(UUID actorId, UUID reportId) {
		requireAdmin(actorId);
		AdminReport report = requireReport(reportId);
		return new ReportFile(filename(report, "pdf"), PDF, objectStorage.require(report.getPdfKey()));
	}

	@Transactional(readOnly = true)
	public ReportFile xlsx(UUID actorId, UUID reportId) {
		requireAdmin(actorId);
		AdminReport report = requireReport(reportId);
		return new ReportFile(filename(report, "xlsx"), XLSX, objectStorage.require(report.getXlsxKey()));
	}

	@Transactional
	public void delete(UUID actorId, UUID reportId) {
		requireAdmin(actorId);
		AdminReport report = requireReport(reportId);
		adminReportRepository.delete(report);
		storedObjectCleanup.deleteAfterCommit(report.getPdfKey());
		storedObjectCleanup.deleteAfterCommit(report.getXlsxKey());
	}

	private void store(String key, byte[] bytes, String contentType) {
		objectStorage.put(key, bytes, contentType);
		storedObjectCleanup.deleteIfRolledBack(key);
	}

	private AppUser requireAdmin(UUID actorId) {
		return AdminAccess.requireAdmin(domainLookupService.requireUser(actorId));
	}

	private AdminReport requireReport(UUID reportId) {
		return adminReportRepository.findById(reportId)
				.orElseThrow(() -> new ResourceNotFoundException("Report not found."));
	}

	/** {@code menton-rapor-2026-10-01-2026-12-22.pdf}: the period says which report it is. */
	static String filename(AdminReport report, String extension) {
		return "menton-rapor-" + report.getPeriodFrom() + "-" + report.getPeriodTo() + "." + extension;
	}

	private static AdminReportResponse toResponse(AdminReport report) {
		return new AdminReportResponse(report.getId(), report.getProgramNames(), report.getPeriodFrom(),
				report.getPeriodTo(), report.getNote(), report.isIncludeScores(), report.isIncludeComments(),
				report.getCreatedBy() == null ? null : report.getCreatedBy().getFullName(), report.getCreatedAt());
	}
}
