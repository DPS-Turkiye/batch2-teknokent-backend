package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.MeetingCapPeriod;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateInstantBookingRequest;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilityRuleRequest;
import com.dps.teknokent.dto.requests.CreateMentorAvailabilitySlotRequest;
import com.dps.teknokent.dto.requests.UpdateMentorMeetingCapRequest;
import com.dps.teknokent.dto.requests.UpdateMentorProfileRequest;
import com.dps.teknokent.dto.responses.MentorAvailabilityWeekResponse;
import com.dps.teknokent.dto.responses.MentorInstantBookingResponse;
import com.dps.teknokent.dto.responses.MentorMeetingCapResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorRatingResponse;
import com.dps.teknokent.dto.responses.MentorRequestPauseResponse;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.service.InstantBookingService;
import com.dps.teknokent.service.MentorAvailabilityWeekService;
import com.dps.teknokent.service.MentorIntakeService;
import com.dps.teknokent.service.MentorMeetingCapService;
import com.dps.teknokent.service.MentorProfileService;
import com.dps.teknokent.service.MentorRatingService;

@WebMvcTest(MentorProfileController.class)
@Import(SecurityConfig.class)
class MentorProfileControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private MentorMeetingCapService mentorMeetingCapService;
	@MockitoBean
	private MentorProfileService mentorProfileService;
	@MockitoBean
	private MentorRatingService mentorRatingService;
	@MockitoBean
	private MentorAvailabilityWeekService mentorAvailabilityWeekService;
	@MockitoBean
	private MentorIntakeService mentorIntakeService;
	@MockitoBean
	private InstantBookingService instantBookingService;

	@Test
	void requiresAuthentication() throws Exception {
		mockMvc.perform(get("/api/mentors"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void returnsMentorProfiles() throws Exception {
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000002");
		when(mentorProfileService.findReachable(any())).thenReturn(List.of(new MentorProfileResponse(
				mentorId,
				"Dr. Kemal Arslan",
				"kemal.arslan@teknokent.demo",
				"DK",
				"Ürün & Araştırma Direktörü",
				"Trendyol",
				"Bu hafta müsait",
				"~24 saat",
				"Online",
				"Mesajlaşma açık",
				"Yapılandırılmış & Uygulamalı",
				"Çok yüksek",
				"Kullanıcı testi, UX",
				"E-ticaret, SaaS",
				"Seed & MVP",
				List.of("Kullanıcı araştırması"),
				List.of("Kullanıcı testi süreçlerinde deneyimli"),
				List.of())));

		mockMvc.perform(get("/api/mentors").with(signedInAs(UUID.randomUUID())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(mentorId.toString()))
				.andExpect(jsonPath("$[0].fullName").value("Dr. Kemal Arslan"))
				.andExpect(jsonPath("$[0].specialties[0]").value("Kullanıcı araştırması"));
	}

	private static final String PROFILE_UPDATE = """
			{
			  "professionalTitle": "Ürün Danışmanı",
			  "company": "Looply",
			  "availabilityLabel": "",
			  "responseTimeLabel": "",
			  "meetingMode": "",
			  "communicationPreference": "",
			  "mentoringStyle": "Yapılandırılmış",
			  "fitLabel": "",
			  "experienceLevel": "Kıdemli",
			  "sectorExperience": "SaaS",
			  "startupStages": "Seed",
			  "specialties": []
			}
			""";

	@Test
	void anyoneSignedInCanReadAMentorsRating() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000701");
		when(mentorRatingService.rating(mentor)).thenReturn(new MentorRatingResponse(4.8, 12, java.util.List.of()));

		mockMvc.perform(get("/api/mentors/{id}/rating", mentor)
				.with(signedInAs(UUID.fromString("00000000-0000-0000-0000-000000000801"), UserRole.MENTOR)))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
				.andExpect(jsonPath("$.average").value(4.8))
				.andExpect(jsonPath("$.feedbackCount").value(12));
	}

	@Test
	void refusesToEditAnotherMentorsProfile() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000702");

		mockMvc.perform(put("/api/mentors/{id}", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content(PROFILE_UPDATE))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void refusesInvalidSchoolsBeforeUpdatingTheProfile() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000701");
		for (String educations : List.of("[null]", "[{\"school\": \" \"}]")) {
			String request = PROFILE_UPDATE.replace("\"specialties\": []",
					"\"specialties\": [], \"educations\": " + educations);
			mockMvc.perform(put("/api/mentors/{id}", mentor)
					.with(signedInAs(mentor, UserRole.MENTOR))
					.contentType(MediaType.APPLICATION_JSON)
					.content(request))
					.andExpect(status().isBadRequest());
		}
		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void letsAMentorEditTheirOwnProfile() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");

		mockMvc.perform(put("/api/mentors/{id}", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content(PROFILE_UPDATE))
				.andExpect(status().isOk());

		verify(mentorProfileService).updateProfile(eq(signedIn), any(UpdateMentorProfileRequest.class));
	}

	private static final String RULE = """
			{"dayOfWeek": "MONDAY", "startTime": "10:00", "endTime": "12:00", "slotMinutes": 30}""";
	private static final String SLOT = """
			{"startsAt": "2099-01-05T10:00:00Z", "durationMinutes": 30}""";

	// The browser reaches these with the mentor's own token; the id in the path is the only thing naming whose
	// availability changes, so a token may only name itself.
	@Test
	void refusesTouchingAnotherMentorsAvailability() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000702");
		UUID item = UUID.fromString("00000000-0000-0000-0000-000000000703");

		for (MockHttpServletRequestBuilder call : List.of(
				get("/api/mentors/{id}/availability-rules", otherMentor),
				post("/api/mentors/{id}/availability-rules", otherMentor)
						.contentType(MediaType.APPLICATION_JSON).content(RULE),
				delete("/api/mentors/{id}/availability-rules/{ruleId}", otherMentor, item),
				post("/api/mentors/{id}/availability", otherMentor)
						.contentType(MediaType.APPLICATION_JSON).content(SLOT),
				delete("/api/mentors/{id}/availability/{slotId}", otherMentor, item))) {
			mockMvc.perform(call.with(signedInAs(signedIn, UserRole.MENTOR)))
					.andExpect(status().isBadRequest());
		}

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void letsAMentorChangeTheirOwnAvailability() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000701");
		UUID item = UUID.fromString("00000000-0000-0000-0000-000000000703");

		mockMvc.perform(post("/api/mentors/{id}/availability", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON).content(SLOT))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/api/mentors/{id}/availability-rules", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON).content(RULE))
				.andExpect(status().isCreated());
		mockMvc.perform(delete("/api/mentors/{id}/availability/{slotId}", signedIn, item)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isNoContent());

		verify(mentorProfileService).createAvailabilitySlot(eq(signedIn),
				any(CreateMentorAvailabilitySlotRequest.class));
		verify(mentorProfileService).createAvailabilityRule(eq(signedIn),
				any(CreateMentorAvailabilityRuleRequest.class));
		verify(mentorProfileService).deleteAvailabilitySlot(signedIn, item);
	}

	@Test
	void refusesAnAvailabilityChangeWithoutAnAccountSession() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000701");

		mockMvc.perform(post("/api/mentors/{id}/availability", mentor)
				.with(user("test-user"))
				.contentType(MediaType.APPLICATION_JSON).content(SLOT))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void readsAMentorAndTheirOpenTimesAsTheSignedInCaller() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000811");
		UUID mentee = UUID.fromString("00000000-0000-0000-0000-000000000812");

		mockMvc.perform(get("/api/mentors/{id}", mentor).with(signedInAs(mentee, UserRole.MENTOR)))
				.andExpect(status().isOk());
		mockMvc.perform(get("/api/mentors/{id}/availability", mentor).with(signedInAs(mentee, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findReadable(mentor, mentee);
		verify(mentorProfileService).findReadableAvailability(mentor, mentee);
	}

	@Test
	void aSignedInCallerReadsAMentorAsThemselvesWhateverActorIsSent() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000813");
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000814");

		mockMvc.perform(get("/api/mentors/{id}", mentor).param("actorId", mentor.toString())
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findReadable(mentor, signedIn);
	}

	@Test
	void refusesToReadAnotherMentorsAvailabilitySettings() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(get("/api/mentors/{id}/availability-settings", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void letsAMentorReadTheirOwnAvailabilitySettings() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");

		mockMvc.perform(get("/api/mentors/{id}/availability-settings", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findAvailabilitySettings(signedIn);
	}

	@Test
	void refusesToSaveAnotherMentorsAvailabilitySettings() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(put("/api/mentors/{id}/availability-settings", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"rules": [], "exceptions": [], "menteeCapacity": null,
						 "defaultMeetingDurationMinutes": 45, "meetingBufferMinutes": 15}
						"""))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void listsTheMentorsTheNamedMenteeCanReach() throws Exception {
		UUID menteeId = UUID.fromString("00000000-0000-0000-0000-000000000101");
		when(mentorProfileService.findReachable(menteeId)).thenReturn(List.of());

		mockMvc.perform(get("/api/mentors").with(signedInAs(menteeId, UserRole.MENTOR)))
				.andExpect(status().isOk());

		verify(mentorProfileService).findReachable(menteeId);
	}

	// Signed in to Spring, but not as an account (no session cookie or Firebase account): nobody to check.
	@Test
	void readingMentorsNeedsAnAccountSession() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000811");
		mockMvc.perform(get("/api/mentors").with(user("test-user"))).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/mentors/{id}", mentor).with(user("test-user"))).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/mentors/{id}/availability", mentor).with(user("test-user")))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(mentorProfileService);
	}

	@Test
	void givesAMentorTheirOwnAvailabilityWeek() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		when(mentorAvailabilityWeekService.current(signedIn)).thenReturn(new MentorAvailabilityWeekResponse(
				LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13), null, null, true));

		mockMvc.perform(get("/api/mentors/{id}/availability-week", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.weekStart").value("2026-12-07"))
				.andExpect(jsonPath("$.weekEnd").value("2026-12-13"))
				.andExpect(jsonPath("$.confirmedAt").doesNotExist())
				.andExpect(jsonPath("$.promptDue").value(true));
	}

	@Test
	void confirmsAndDismissesTheSignedInMentorsWeek() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		Instant now = Instant.parse("2026-12-08T08:00:00Z");
		when(mentorAvailabilityWeekService.confirm(signedIn)).thenReturn(new MentorAvailabilityWeekResponse(
				LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13), now, null, false));
		when(mentorAvailabilityWeekService.dismiss(signedIn)).thenReturn(new MentorAvailabilityWeekResponse(
				LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13), null, now, false));

		mockMvc.perform(post("/api/mentors/{id}/availability-week/confirm", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.confirmedAt").value("2026-12-08T08:00:00Z"))
				.andExpect(jsonPath("$.promptDue").value(false));
		mockMvc.perform(post("/api/mentors/{id}/availability-week/dismiss", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.dismissedAt").value("2026-12-08T08:00:00Z"));
	}

	@Test
	void refusesAnotherMentorsAvailabilityWeek() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(get("/api/mentors/{id}/availability-week", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/mentors/{id}/availability-week/confirm", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/mentors/{id}/availability-week/dismiss", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorAvailabilityWeekService);
	}

	@Test
	void theAvailabilityWeekNeedsASignedInCaller() throws Exception {
		UUID mentor = UUID.fromString("00000000-0000-0000-0000-000000000801");

		mockMvc.perform(get("/api/mentors/{id}/availability-week", mentor)).andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/mentors/{id}/availability-week/confirm", mentor))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(mentorAvailabilityWeekService);
	}

	@Test
	void aMentorReadsAndChangesWhetherTheyTakeNewRequests() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		when(mentorIntakeService.findPause(signedIn)).thenReturn(new MentorRequestPauseResponse(false));
		when(mentorIntakeService.updatePause(signedIn, true)).thenReturn(new MentorRequestPauseResponse(true));

		mockMvc.perform(get("/api/mentors/{id}/request-pause", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.paused").value(false));
		mockMvc.perform(put("/api/mentors/{id}/request-pause", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"paused\": true}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.paused").value(true));
	}

	@Test
	void nobodyElseReadsOrChangesAMentorsPause() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(get("/api/mentors/{id}/request-pause", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(put("/api/mentors/{id}/request-pause", otherMentor)
				.with(signedInAs(signedIn, UserRole.ADMIN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"paused\": true}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/mentors/{id}/request-pause", otherMentor)).andExpect(status().isUnauthorized());

		verifyNoInteractions(mentorIntakeService);
	}

	@Test
	void aPauseWithoutAValueIsRefused() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");

		mockMvc.perform(put("/api/mentors/{id}/request-pause", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorIntakeService);
	}

	@Test
	void aMentorReadsAndSetsTheirOwnMeetingCap() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		when(mentorMeetingCapService.find(signedIn)).thenReturn(new MentorMeetingCapResponse(null, null, 0));
		when(mentorMeetingCapService.update(signedIn, new UpdateMentorMeetingCapRequest(2, MeetingCapPeriod.WEEK)))
				.thenReturn(new MentorMeetingCapResponse(2, MeetingCapPeriod.WEEK, 1));

		mockMvc.perform(get("/api/mentors/{id}/meeting-cap", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.limit").doesNotExist())
				.andExpect(jsonPath("$.used").value(0));
		mockMvc.perform(put("/api/mentors/{id}/meeting-cap", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"limit\": 2, \"period\": \"WEEK\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.limit").value(2))
				.andExpect(jsonPath("$.period").value("WEEK"))
				.andExpect(jsonPath("$.used").value(1));
	}

	@Test
	void nobodyElseReadsOrChangesAMentorsMeetingCap() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(get("/api/mentors/{id}/meeting-cap", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(put("/api/mentors/{id}/meeting-cap", otherMentor)
				.with(signedInAs(signedIn, UserRole.ADMIN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"limit\": 2, \"period\": \"WEEK\"}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/mentors/{id}/meeting-cap", otherMentor)).andExpect(status().isUnauthorized());

		verifyNoInteractions(mentorMeetingCapService);
	}

	@ParameterizedTest
	@ValueSource(strings = { "{\"limit\": 2}", "{\"period\": \"MONTH\"}", "{\"limit\": 0, \"period\": \"WEEK\"}",
			"{\"limit\": 51, \"period\": \"WEEK\"}", "{\"limit\": 2, \"period\": \"DAY\"}" })
	void aCapWithoutBothALimitAndAPeriodOrOutOfBoundsIsRefused(String body) throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");

		mockMvc.perform(put("/api/mentors/{id}/meeting-cap", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(mentorMeetingCapService);
	}

	@Test
	void aMentorReadsAndSetsTheirOwnInstantBooking() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		when(instantBookingService.find(signedIn)).thenReturn(new MentorInstantBookingResponse(false));
		when(instantBookingService.update(signedIn, true)).thenReturn(new MentorInstantBookingResponse(true));

		mockMvc.perform(get("/api/mentors/{id}/instant-booking", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.enabled").value(false));
		mockMvc.perform(put("/api/mentors/{id}/instant-booking", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"enabled\": true}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.enabled").value(true));
	}

	@Test
	void nobodyElseReadsOrChangesAMentorsInstantBooking() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID otherMentor = UUID.fromString("00000000-0000-0000-0000-000000000802");

		mockMvc.perform(get("/api/mentors/{id}/instant-booking", otherMentor)
				.with(signedInAs(signedIn, UserRole.MENTOR)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(put("/api/mentors/{id}/instant-booking", otherMentor)
				.with(signedInAs(signedIn, UserRole.ADMIN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"enabled\": true}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(put("/api/mentors/{id}/instant-booking", signedIn)
				.with(signedInAs(signedIn, UserRole.MENTOR))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/mentors/{id}/instant-booking", otherMentor)).andExpect(status().isUnauthorized());

		verifyNoInteractions(instantBookingService);
	}

	@Test
	void aStartupMemberBooksForThemselvesWhateverTheBodySays() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000901");
		UUID mentorId = UUID.fromString("00000000-0000-0000-0000-000000000801");
		UUID slotId = UUID.fromString("00000000-0000-0000-0000-000000000701");

		mockMvc.perform(post("/api/mentors/{id}/instant-bookings", mentorId)
				.with(signedInAs(signedIn, UserRole.MENTEE))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"slotId\": \"" + slotId + "\", \"topic\": \"Yatırım\", \"note\": \"Sunum\","
						+ " \"actorId\": \"" + UUID.randomUUID() + "\"}"))
				.andExpect(status().isCreated());

		verify(instantBookingService).book(signedIn, mentorId,
				new CreateInstantBookingRequest(slotId, "Yatırım", "Sunum"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{\"topic\": \"Yatırım\", \"note\": \"Sunum\"}",
			"{\"slotId\": \"00000000-0000-0000-0000-000000000701\", \"topic\": \" \", \"note\": \"Sunum\"}",
			"{\"slotId\": \"00000000-0000-0000-0000-000000000701\", \"topic\": \"Yatırım\"}" })
	void aBookingWithoutATimeATopicOrANoteIsRefused(String body) throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000901");

		mockMvc.perform(post("/api/mentors/{id}/instant-bookings", UUID.randomUUID())
				.with(signedInAs(signedIn, UserRole.MENTEE))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(instantBookingService);
	}

	@Test
	void aNoteLongerThanFiveHundredCharactersIsRefused() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000901");

		mockMvc.perform(post("/api/mentors/{id}/instant-bookings", UUID.randomUUID())
				.with(signedInAs(signedIn, UserRole.MENTEE))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"slotId\": \"00000000-0000-0000-0000-000000000701\", \"topic\": \"Yatırım\","
						+ " \"note\": \"" + "a".repeat(501) + "\"}"))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(instantBookingService);
	}

	@Test
	void aRefusedBookingCarriesItsCode() throws Exception {
		UUID signedIn = UUID.fromString("00000000-0000-0000-0000-000000000901");
		when(instantBookingService.book(eq(signedIn), any(), any()))
				.thenThrow(new ConflictException("Zaten bir rezervasyonun var.", "INSTANT_BOOKING_HELD"));

		mockMvc.perform(post("/api/mentors/{id}/instant-bookings", UUID.randomUUID())
				.with(signedInAs(signedIn, UserRole.MENTEE))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"slotId\": \"00000000-0000-0000-0000-000000000701\", \"topic\": \"Yatırım\","
						+ " \"note\": \"Sunum\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INSTANT_BOOKING_HELD"));
	}
}
