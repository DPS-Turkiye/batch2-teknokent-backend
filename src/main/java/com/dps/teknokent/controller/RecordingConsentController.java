package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.AnswerRecordingConsentRequest;
import com.dps.teknokent.dto.responses.RecordingConsentMeetingResponse;
import com.dps.teknokent.dto.responses.RecordingConsentResponse;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.RecordingConsentService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Consent to the meeting assistant. Everyone answers for themselves: the caller is always the signed-in account. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Recording consent")
public class RecordingConsentController {

	private final RecordingConsentService consentService;

	/** The upcoming meetings the caller has not answered for, or said they are not coming to. */
	@GetMapping("/api/recording-consents/open")
	public List<RecordingConsentMeetingResponse> findOpen() {
		return consentService.findOpen(CurrentActor.requireSignedIn());
	}

	/** The meetings the caller said yes to and can still withdraw from. */
	@GetMapping("/api/recording-consents")
	public List<RecordingConsentMeetingResponse> findGiven() {
		return consentService.findGiven(CurrentActor.requireSignedIn());
	}

	@GetMapping("/api/meetings/{id}/recording-consent")
	public RecordingConsentResponse find(@PathVariable UUID id) {
		return consentService.find(id, CurrentActor.requireSignedIn());
	}

	@PostMapping("/api/meetings/{id}/recording-consent")
	public RecordingConsentResponse answer(@PathVariable UUID id,
			@Valid @RequestBody AnswerRecordingConsentRequest request) {
		return consentService.answer(id, CurrentActor.requireSignedIn(), request);
	}
}
