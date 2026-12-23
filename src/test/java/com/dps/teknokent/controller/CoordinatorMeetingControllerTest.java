package com.dps.teknokent.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.MeetingCadence;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.CoordinatorMeetingDetailResponse;
import com.dps.teknokent.dto.responses.CoordinatorMeetingListResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.CoordinatorMeetingService;
import com.dps.teknokent.util.MeetingsExport;

@WebMvcTest(CoordinatorMeetingController.class)
@Import(SecurityConfig.class)
class CoordinatorMeetingControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private CoordinatorMeetingService coordinatorMeetingService;

	private static final UUID SIGNED_IN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c9");
	private static final UUID OTHER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
	private static final UUID MENTOR_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID MEETING_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

	@Test
	void requiresAuthentication() throws Exception {
		mockMvc.perform(get("/api/coordinator/meetings")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/coordinator/meetings/export")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/coordinator/meetings/{id}", MEETING_ID)).andExpect(status().isUnauthorized());
		verifyNoInteractions(coordinatorMeetingService);
	}

	@Test
	void listsForTheSignedInCallerWithEveryFilterParsedAndAnActorIdIgnored() throws Exception {
		LocalDate from = LocalDate.of(2026, 9, 1);
		LocalDate to = LocalDate.of(2026, 9, 30);
		when(coordinatorMeetingService.list(SIGNED_IN_ID, from, to, PROGRAM_ID, MENTOR_ID, MeetingListStatus.NO_SHOW,
				2, 50)).thenReturn(list(from, to));

		mockMvc.perform(get("/api/coordinator/meetings")
				.param("from", "2026-09-01")
				.param("to", "2026-09-30")
				.param("programId", PROGRAM_ID.toString())
				.param("mentorId", MENTOR_ID.toString())
				.param("status", "NO_SHOW")
				.param("page", "2")
				.param("size", "50")
				.param("actorId", OTHER_ID.toString())
				.with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.meetings.content[0].organizationName").value("Lumen"))
				.andExpect(jsonPath("$.meetings.content[0].status").value("NO_SHOW"))
				.andExpect(jsonPath("$.meetings.content[0].cadence").value("SINGLE"))
				.andExpect(jsonPath("$.statusCounts[0].count").value(1));
	}

	@Test
	void withoutParametersTheServiceGetsTheDefaults() throws Exception {
		when(coordinatorMeetingService.list(SIGNED_IN_ID, null, null, null, null, null, 0, 25))
				.thenReturn(list(LocalDate.of(2026, 8, 17), LocalDate.of(2026, 10, 16)));

		mockMvc.perform(get("/api/coordinator/meetings").with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.from").value("2026-08-17"));
	}

	@Test
	void theExcelIsTheSignedInCallersWithTheSameFiltersAndIsNeverCached() throws Exception {
		LocalDate from = LocalDate.of(2026, 9, 1);
		LocalDate to = LocalDate.of(2026, 9, 30);
		when(coordinatorMeetingService.export(SIGNED_IN_ID, from, to, PROGRAM_ID, MENTOR_ID,
				MeetingListStatus.NO_SHOW)).thenReturn(new MeetingsExport.Content(from, to,
						List.of(new MeetingsExport.Line(row(), List.of("Finansman"), false))));

		mockMvc.perform(get("/api/coordinator/meetings/export")
				.param("from", "2026-09-01")
				.param("to", "2026-09-30")
				.param("programId", PROGRAM_ID.toString())
				.param("mentorId", MENTOR_ID.toString())
				.param("status", "NO_SHOW")
				.param("actorId", OTHER_ID.toString())
				.with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
				.andExpect(header().string("Content-Disposition",
						containsString("gorusme-listesi-2026-09-01-2026-09-30.xlsx")))
				.andExpect(header().string("Cache-Control", containsString("no-store")));
	}

	@Test
	void anUnknownStatusIsABadRequest() throws Exception {
		mockMvc.perform(get("/api/coordinator/meetings").param("status", "LOST").with(authentication(signedIn())))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(coordinatorMeetingService);
	}

	@Test
	void theDetailIsTheSignedInCallers() throws Exception {
		when(coordinatorMeetingService.detail(SIGNED_IN_ID, MEETING_ID))
				.thenReturn(new CoordinatorMeetingDetailResponse(
						row(), "Yatırımcı sunumu", "Zeynep Kaya", null, Instant.parse("2026-09-10T08:00:00Z"), null,
						List.of(new CoordinatorMeetingDetailResponse.Rating(MeetingFeedbackSide.MENTOR, List.of(5),
								Instant.parse("2026-09-10T09:00:00Z")))));

		mockMvc.perform(get("/api/coordinator/meetings/{id}", MEETING_ID).with(authentication(signedIn())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.goal").value("Yatırımcı sunumu"))
				.andExpect(jsonPath("$.ratings[0].side").value("MENTOR"))
				.andExpect(jsonPath("$.meeting.mentorName").value("Ayşe Demir"));
	}

	private static CoordinatorMeetingListResponse list(LocalDate from, LocalDate to) {
		return new CoordinatorMeetingListResponse(from, to, PageResponse.of(List.of(row()), 0, 25, 1),
				List.of(new CoordinatorMeetingListResponse.Option(PROGRAM_ID, "METU Stars 2026")),
				List.of(new CoordinatorMeetingListResponse.Option(MENTOR_ID, "Ayşe Demir")),
				List.of(new CoordinatorMeetingListResponse.StatusCount(MeetingListStatus.NO_SHOW, 1)));
	}

	private static CoordinatorMeetingListResponse.Row row() {
		return new CoordinatorMeetingListResponse.Row(MEETING_ID, Instant.parse("2026-09-10T07:00:00Z"), 45,
				PROGRAM_ID, "METU Stars 2026", MENTOR_ID, "Ayşe Demir", UUID.randomUUID(), "Lumen", "Finansal model",
				MeetingMode.ONLINE, MeetingCadence.SINGLE, MeetingListStatus.NO_SHOW, null, null, false);
	}

	private static UsernamePasswordAuthenticationToken signedIn() {
		return new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(SIGNED_IN_ID, "elif@tekno.test", UserRole.COORDINATOR, UserAccountStatus.APPROVED,
						"uid"),
				null, List.of());
	}
}
