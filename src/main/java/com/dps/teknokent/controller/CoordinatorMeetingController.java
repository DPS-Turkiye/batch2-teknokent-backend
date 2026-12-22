package com.dps.teknokent.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.dto.responses.CoordinatorMeetingDetailResponse;
import com.dps.teknokent.dto.responses.CoordinatorMeetingListResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.CoordinatorMeetingService;
import com.dps.teknokent.util.Downloads;
import com.dps.teknokent.util.MeetingsExport;
import com.dps.teknokent.util.SessionsExport;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/coordinator/meetings")
@RequiredArgsConstructor
@Tag(name = "Coordinator meetings")
public class CoordinatorMeetingController {

	private final CoordinatorMeetingService coordinatorMeetingService;

	/**
	 * {@code from} and {@code to} are inclusive days in the app's time zone; the last and next 30 days without them.
	 */
	@GetMapping
	public CoordinatorMeetingListResponse list(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate to,
			@RequestParam(required = false) @Nullable UUID programId,
			@RequestParam(required = false) @Nullable UUID mentorId,
			@RequestParam(required = false) @Nullable MeetingListStatus status,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		return coordinatorMeetingService.list(CurrentActor.requireSignedIn(), from, to, programId, mentorId, status,
				page, size);
	}

	/** The same meetings as {@link #list} for the same filters, all pages, as an Excel file. */
	@GetMapping("/export")
	public ResponseEntity<byte[]> export(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate to,
			@RequestParam(required = false) @Nullable UUID programId,
			@RequestParam(required = false) @Nullable UUID mentorId,
			@RequestParam(required = false) @Nullable MeetingListStatus status) {
		MeetingsExport.Content content = coordinatorMeetingService.export(CurrentActor.requireSignedIn(), from, to,
				programId, mentorId, status);
		return Downloads.attachment(MeetingsExport.write(content), MeetingsExport.filename(content),
				SessionsExport.contentType(SessionsExport.Format.XLSX));
	}

	@GetMapping("/{id}")
	public CoordinatorMeetingDetailResponse detail(@PathVariable UUID id) {
		return coordinatorMeetingService.detail(CurrentActor.requireSignedIn(), id);
	}
}
