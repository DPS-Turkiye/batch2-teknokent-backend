package com.dps.teknokent.controller;

import static com.dps.teknokent.security.TestSessions.signedInAs;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.ProgramWeekMaterialResponse;
import com.dps.teknokent.service.ProgramWeekMaterialService;

@WebMvcTest(ProgramWeekMaterialController.class)
@Import(SecurityConfig.class)
class ProgramWeekMaterialControllerTest {

	private static final UUID COORDINATOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID MENTEE = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
	private static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
	private static final UUID MATERIAL_ID = UUID.fromString("00000000-0000-0000-0000-0000000000f1");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private ProgramWeekMaterialService service;

	@Test
	void everyPathNeedsASignedInCaller() throws Exception {
		mockMvc.perform(multipart("/api/coordinator/programs/{id}/weeks/{week}/materials", PROGRAM_ID, 3).file(pdf()))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/programs/mine/weeks/materials")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/programs/mine/weeks/materials/{id}/content", MATERIAL_ID))
				.andExpect(status().isUnauthorized());
		verifyNoInteractions(service);
	}

	@Test
	void theCoordinatorUploadsAsTheSignedInUser() throws Exception {
		when(service.upload(eq(COORDINATOR), eq(PROGRAM_ID), eq(3), any())).thenReturn(material());

		mockMvc.perform(multipart("/api/coordinator/programs/{id}/weeks/{week}/materials", PROGRAM_ID, 3)
				.file(pdf())
				.with(signedInAs(COORDINATOR, UserRole.COORDINATOR)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.week").value(3))
				.andExpect(jsonPath("$.filename").value("Hafta 3.pdf"));
	}

	@Test
	void theCoordinatorListsAndRemovesAWeeksFile() throws Exception {
		when(service.ofProgram(COORDINATOR, PROGRAM_ID)).thenReturn(List.of(material()));

		mockMvc.perform(get("/api/coordinator/programs/{id}/weeks/materials", PROGRAM_ID)
				.with(signedInAs(COORDINATOR, UserRole.COORDINATOR)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(MATERIAL_ID.toString()));
		mockMvc.perform(delete("/api/coordinator/programs/{id}/weeks/{week}/materials/{material}", PROGRAM_ID, 3,
				MATERIAL_ID).with(signedInAs(COORDINATOR, UserRole.COORDINATOR)))
				.andExpect(status().isNoContent());
		verify(service).delete(COORDINATOR, PROGRAM_ID, 3, MATERIAL_ID);
	}

	@Test
	void aParticipantDownloadsAFileAsAnAttachment() throws Exception {
		when(service.participantContent(MENTEE, null, MATERIAL_ID)).thenReturn(
				new ProgramWeekMaterialService.MaterialContent("Hafta 3.pdf", "application/pdf",
						"%PDF".getBytes(UTF_8)));

		mockMvc.perform(get("/api/programs/mine/weeks/materials/{id}/content", MATERIAL_ID)
				.with(signedInAs(MENTEE, UserRole.MENTEE)))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Content-Disposition",
						org.hamcrest.Matchers.startsWith("attachment")))
				.andExpect(content().bytes("%PDF".getBytes(UTF_8)));
	}

	@Test
	void someoneOutsideTheProgramIsRefused() throws Exception {
		when(service.forParticipant(MENTEE, PROGRAM_ID))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "participants only"));

		mockMvc.perform(get("/api/programs/mine/weeks/materials").param("programId", PROGRAM_ID.toString())
				.with(signedInAs(MENTEE, UserRole.MENTEE)))
				.andExpect(status().isForbidden());
	}

	private static ProgramWeekMaterialResponse material() {
		return new ProgramWeekMaterialResponse(MATERIAL_ID, 3, "Hafta 3.pdf", "application/pdf", 4,
				Instant.parse("2026-12-02T10:00:00Z"));
	}

	private static MockMultipartFile pdf() {
		return new MockMultipartFile("file", "Hafta 3.pdf", "application/pdf", "%PDF".getBytes(UTF_8));
	}
}
