package com.dps.teknokent.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.CreateInstantBookingRequest;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilityRuleRequest;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilitySlotRequest;
import com.dps.teknokent.dto.requests.UpdateMentorAvailabilitySettingsRequest;
import com.dps.teknokent.dto.requests.UpdateMentorInstantBookingRequest;
import com.dps.teknokent.dto.requests.UpdateMentorMeetingCapRequest;
import com.dps.teknokent.dto.requests.UpdateMentorProfileRequest;
import com.dps.teknokent.dto.requests.UpdateMentorRequestPauseRequest;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilityRuleResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySettingsResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilitySlotResponse;
import com.dps.teknokent.dto.responses.MentorAvailabilityWeekResponse;
import com.dps.teknokent.dto.responses.MentorInstantBookingResponse;
import com.dps.teknokent.dto.responses.MentorMeetingCapResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorRatingResponse;
import com.dps.teknokent.dto.responses.MentorRequestPauseResponse;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.security.CurrentActor;
import com.dps.teknokent.service.InstantBookingService;
import com.dps.teknokent.service.MentorAvailabilityWeekService;
import com.dps.teknokent.service.MentorIntakeService;
import com.dps.teknokent.service.MentorMeetingCapService;
import com.dps.teknokent.service.MentorProfileService;
import com.dps.teknokent.service.MentorRatingService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/mentors")
@RequiredArgsConstructor
@Tag(name = "Mentors")
public class MentorProfileController {

	private final MentorProfileService mentorProfileService;
	private final MentorRatingService mentorRatingService;
	private final MentorAvailabilityWeekService mentorAvailabilityWeekService;
	private final MentorIntakeService mentorIntakeService;
	private final MentorMeetingCapService mentorMeetingCapService;
	private final InstantBookingService instantBookingService;

	/** A mentee in a program sees only that program's accepted mentors; everyone else sees them all. */
	@GetMapping
	public List<MentorProfileResponse> findAll(@RequestParam(required = false) UUID actorId) {
		return mentorProfileService.findReachable(CurrentActor.resolve(actorId));
	}

	/** An approved mentor for anyone; a mentor who is not approved yet only for themselves. */
	@GetMapping("/{id}")
	public MentorProfileResponse findById(@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		return mentorProfileService.findReadable(id, CurrentActor.resolve(actorId));
	}

	@GetMapping("/{id}/rating")
	public MentorRatingResponse rating(@PathVariable UUID id) {
		return mentorRatingService.rating(id);
	}

	@PutMapping("/{id}")
	public MentorProfileResponse updateProfile(
			@PathVariable UUID id,
			@Valid @RequestBody UpdateMentorProfileRequest request) {
		requireOwn(id, "You can only edit your own mentor profile");
		return mentorProfileService.updateProfile(id, request);
	}

	@GetMapping("/{id}/availability-rules")
	public List<MentorAvailabilityRuleResponse> findAvailabilityRules(@PathVariable UUID id) {
		requireOwn(id, "You can only read your own availability rules");
		return mentorProfileService.findAvailabilityRules(id);
	}

	@GetMapping("/{id}/availability-settings")
	public MentorAvailabilitySettingsResponse findAvailabilitySettings(@PathVariable UUID id) {
		requireOwn(id, "You can only read your own availability settings");
		return mentorProfileService.findAvailabilitySettings(id);
	}

	@PutMapping("/{id}/availability-settings")
	public MentorAvailabilitySettingsResponse updateAvailabilitySettings(
			@PathVariable UUID id,
			@Valid @RequestBody UpdateMentorAvailabilitySettingsRequest request) {
		requireOwn(id, "You can only edit your own availability settings");
		return mentorProfileService.updateAvailabilitySettings(id, request);
	}

	/** Whether the signed-in mentor has new requests turned off. */
	@GetMapping("/{id}/request-pause")
	public MentorRequestPauseResponse findRequestPause(@PathVariable UUID id) {
		requireOwn(id, "You can only read your own request settings");
		return mentorIntakeService.findPause(id);
	}

	@PutMapping("/{id}/request-pause")
	public MentorRequestPauseResponse updateRequestPause(
			@PathVariable UUID id,
			@Valid @RequestBody UpdateMentorRequestPauseRequest request) {
		requireOwn(id, "You can only change your own request settings");
		return mentorIntakeService.updatePause(id, request.paused());
	}

	/** The signed-in mentor's cap on meetings a week or a month. */
	@GetMapping("/{id}/meeting-cap")
	public MentorMeetingCapResponse findMeetingCap(@PathVariable UUID id) {
		requireOwn(id, "You can only read your own request settings");
		return mentorMeetingCapService.find(id);
	}

	@PutMapping("/{id}/meeting-cap")
	public MentorMeetingCapResponse updateMeetingCap(
			@PathVariable UUID id,
			@Valid @RequestBody UpdateMentorMeetingCapRequest request) {
		requireOwn(id, "You can only change your own request settings");
		return mentorMeetingCapService.update(id, request);
	}

	/** Whether the signed-in mentor lets startups book their open times outright. */
	@GetMapping("/{id}/instant-booking")
	public MentorInstantBookingResponse findInstantBooking(@PathVariable UUID id) {
		requireOwn(id, "You can only read your own request settings");
		return instantBookingService.find(id);
	}

	@PutMapping("/{id}/instant-booking")
	public MentorInstantBookingResponse updateInstantBooking(
			@PathVariable UUID id,
			@Valid @RequestBody UpdateMentorInstantBookingRequest request) {
		requireOwn(id, "You can only change your own request settings");
		return instantBookingService.update(id, request.enabled());
	}

	/** The signed-in startup member books one of the mentor's open times; the meeting is confirmed at once. */
	@PostMapping("/{id}/instant-bookings")
	@ResponseStatus(HttpStatus.CREATED)
	public MeetingResponse book(@PathVariable UUID id, @Valid @RequestBody CreateInstantBookingRequest request) {
		return instantBookingService.book(CurrentActor.resolve(null), id, request);
	}

	/** This week's "are your times still right?" check for the signed-in mentor. */
	@GetMapping("/{id}/availability-week")
	public MentorAvailabilityWeekResponse findAvailabilityWeek(@PathVariable UUID id) {
		requireOwn(id, "You can only read your own availability");
		return mentorAvailabilityWeekService.current(id);
	}

	@PostMapping("/{id}/availability-week/confirm")
	public MentorAvailabilityWeekResponse confirmAvailabilityWeek(@PathVariable UUID id) {
		requireOwn(id, "You can only change your own availability");
		return mentorAvailabilityWeekService.confirm(id);
	}

	@PostMapping("/{id}/availability-week/dismiss")
	public MentorAvailabilityWeekResponse dismissAvailabilityWeek(@PathVariable UUID id) {
		requireOwn(id, "You can only change your own availability");
		return mentorAvailabilityWeekService.dismiss(id);
	}

	@PostMapping("/{id}/availability-rules")
	@ResponseStatus(HttpStatus.CREATED)
	public MentorAvailabilityRuleResponse createAvailabilityRule(
			@PathVariable UUID id,
			@Valid @RequestBody CreateMentorAvailabilityRuleRequest request) {
		requireOwn(id, "You can only change your own availability");
		return mentorProfileService.createAvailabilityRule(id, request);
	}

	@DeleteMapping("/{id}/availability-rules/{ruleId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteAvailabilityRule(@PathVariable UUID id, @PathVariable UUID ruleId) {
		requireOwn(id, "You can only change your own availability");
		mentorProfileService.deleteAvailabilityRule(id, ruleId);
	}

	@GetMapping("/{id}/availability")
	public List<MentorAvailabilitySlotResponse> findAvailability(
			@PathVariable UUID id, @RequestParam(required = false) UUID actorId) {
		return mentorProfileService.findReadableAvailability(id, CurrentActor.resolve(actorId));
	}

	@PostMapping("/{id}/availability")
	@ResponseStatus(HttpStatus.CREATED)
	public MentorAvailabilitySlotResponse createAvailabilitySlot(
			@PathVariable UUID id,
			@Valid @RequestBody CreateMentorAvailabilitySlotRequest request) {
		requireOwn(id, "You can only change your own availability");
		return mentorProfileService.createAvailabilitySlot(id, request);
	}

	@DeleteMapping("/{id}/availability/{slotId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteAvailabilitySlot(@PathVariable UUID id, @PathVariable UUID slotId) {
		requireOwn(id, "You can only change your own availability");
		mentorProfileService.deleteAvailabilitySlot(id, slotId);
	}

	/**
	 * A signed-in mentor may only act on their own id.
	 */
	private static void requireOwn(UUID id, String message) {
		if (!CurrentActor.resolve(id).equals(id)) {
			throw new InvalidRequestException(message);
		}
	}
}
