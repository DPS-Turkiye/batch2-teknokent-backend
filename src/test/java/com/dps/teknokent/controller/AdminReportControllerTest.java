package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateAdminReportRequest;
import com.dps.teknokent.dto.responses.AdminReportResponse;
import com.dps.teknokent.service.AdminReportService;

@WebMvcTest(AdminReportController.class)
@Import(SecurityConfig.class)
class AdminReportControllerTest {

	private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID COORDINATOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID PROGRAM = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID REPORT = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private AdminReportService service;

	@Test
	void everyPathNeedsASignedInCaller() throws Exception {
		mockMvc.perform(get("/api/admin/reports")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/admin/reports/{id}/pdf", REPORT)).andExpect(status().isUnauthorized());
		verifyNoInteractions(service);
	}

	@Test
	void aCoordinatorIsRefusedBeforeTheService() throws Exception {
		mockMvc.perform(get("/api/admin/reports").with(signedInAs(COORDINATOR, UserRole.COORDINATOR)))
				.andExpect(status().isForbidden());
		verifyNoInteractions(service);
	}

	@Test
	void theAdminCreatesAReportAsTheSignedInUser() throws Exception {
		when(service.create(eq(ADMIN), any())).thenReturn(report());

		mockMvc.perform(post("/api/admin/reports")
				.with(signedInAs(ADMIN, UserRole.ADMIN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"programIds\":[\"" + PROGRAM + "\"],\"from\":\"2026-10-01\",\"to\":\"2026-12-22\","
						+ "\"note\":\"Yönetim toplantısı\",\"includeScores\":true,\"includeComments\":false}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value(REPORT.toString()))
				.andExpect(jsonPath("$.programNames").value("Atlas Girişim Programı"));
		ArgumentCaptor<CreateAdminReportRequest> request = ArgumentCaptor.forClass(CreateAdminReportRequest.class);
		verify(service).create(eq(ADMIN), request.capture());
		assertThat(request.getValue().programIds()).containsExactly(PROGRAM);
		assertThat(request.getValue().includeScores()).isTrue();
		assertThat(request.getValue().includeComments()).isFalse();
	}

	@Test
	void aReportNeedsAtLeastOneProgramAndBothDates() throws Exception {
		mockMvc.perform(post("/api/admin/reports")
				.with(signedInAs(ADMIN, UserRole.ADMIN))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"programIds\":[],\"from\":\"2026-10-01\"}"))
				.andExpect(status().isBadRequest());
		verifyNoInteractions(service);
	}

	@Test
	void theAdminListsDownloadsAndDeletesReports() throws Exception {
		when(service.list(ADMIN)).thenReturn(List.of(report()));
		when(service.pdf(ADMIN, REPORT)).thenReturn(new AdminReportService.ReportFile(
				"menton-rapor-2026-10-01-2026-12-22.pdf", "application/pdf", new byte[] { 1, 2 }));
		when(service.xlsx(ADMIN, REPORT)).thenReturn(new AdminReportService.ReportFile(
				"menton-rapor-2026-10-01-2026-12-22.xlsx",
				"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[] { 3 }));

		mockMvc.perform(get("/api/admin/reports").with(signedInAs(ADMIN, UserRole.ADMIN)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].createdBy").value("Deniz Arslan"));
		mockMvc.perform(get("/api/admin/reports/{id}/pdf", REPORT).with(signedInAs(ADMIN, UserRole.ADMIN)))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Content-Disposition",
						containsString("menton-rapor-2026-10-01-2026-12-22.pdf")))
				.andExpect(content().bytes(new byte[] { 1, 2 }));
		mockMvc.perform(get("/api/admin/reports/{id}/xlsx", REPORT).with(signedInAs(ADMIN, UserRole.ADMIN)))
				.andExpect(status().isOk())
				.andExpect(content().bytes(new byte[] { 3 }));
		mockMvc.perform(delete("/api/admin/reports/{id}", REPORT).with(signedInAs(ADMIN, UserRole.ADMIN)))
				.andExpect(status().isNoContent());
		verify(service).delete(ADMIN, REPORT);
	}

	private static AdminReportResponse report() {
		return new AdminReportResponse(REPORT, "Atlas Girişim Programı", LocalDate.parse("2026-10-01"),
				LocalDate.parse("2026-12-22"), "Yönetim toplantısı", true, false, "Deniz Arslan",
				Instant.parse("2026-12-22T09:00:00Z"));
	}
}
