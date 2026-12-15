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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.domain.InstitutionKind;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.InstitutionRequest;
import com.dps.teknokent.dto.responses.InstitutionResponse;
import com.dps.teknokent.service.InstitutionService;

@WebMvcTest(AdminInstitutionController.class)
@Import(SecurityConfig.class)
class AdminInstitutionControllerTest {

	private static final UUID SIGNED_IN = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID FORGED = UUID.fromString("00000000-0000-0000-0000-0000000000f0");
	private static final UUID ID = UUID.fromString("40000000-0000-0000-0000-000000000165");
	private static final UUID PROGRAM = UUID.fromString("40000000-0000-0000-0000-000000000010");
	private static final String BODY = "{\"actorId\":\"" + FORGED + "\",\"name\":\"Bilkent\",\"kind\":\"UNIVERSITY\"}";

	@Autowired
	private MockMvc mockMvc;
	@MockitoBean
	private InstitutionService institutionService;

	@Test
	void everyCallActsAsTheSignedInAdminAndNeverAsTheIdInTheRequest() throws Exception {
		MockMultipartFile logo = new MockMultipartFile("file", "logo.png", "image/png", new byte[] { 1 });
		mockMvc.perform(get("/api/admin/institutions").param("actorId", FORGED.toString())
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());
		mockMvc.perform(post("/api/admin/institutions").contentType(MediaType.APPLICATION_JSON).content(BODY)
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isCreated());
		mockMvc.perform(put("/api/admin/institutions/{id}", ID).contentType(MediaType.APPLICATION_JSON).content(BODY)
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());
		mockMvc.perform(delete("/api/admin/institutions/{id}", ID).param("actorId", FORGED.toString())
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isNoContent());
		mockMvc.perform(multipart("/api/admin/institutions/{id}/logo", ID).file(logo)
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());
		mockMvc.perform(delete("/api/admin/institutions/{id}/logo", ID).param("actorId", FORGED.toString())
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());
		mockMvc.perform(put("/api/admin/programs/{id}/institution", PROGRAM).contentType(MediaType.APPLICATION_JSON)
				.content("{\"actorId\":\"" + FORGED + "\",\"institutionId\":\"" + ID + "\"}")
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isOk());

		InstitutionRequest request = new InstitutionRequest(FORGED, "Bilkent", InstitutionKind.UNIVERSITY);
		verify(institutionService).list(SIGNED_IN);
		verify(institutionService).create(SIGNED_IN, request);
		verify(institutionService).update(SIGNED_IN, ID, request);
		verify(institutionService).delete(SIGNED_IN, ID);
		verify(institutionService).uploadLogo(eq(SIGNED_IN), eq(ID), any());
		verify(institutionService).removeLogo(SIGNED_IN, ID);
		verify(institutionService).moveProgram(SIGNED_IN, PROGRAM, ID);
	}

	@Test
	void writesTheKindAsItsNameAndTheLogoAsAPath() throws Exception {
		when(institutionService.list(SIGNED_IN)).thenReturn(List.of(new InstitutionResponse(ID, "Bilkent",
				InstitutionKind.PUBLIC_BODY, "/api/public/institutions/" + ID + "/logo?v=1", false, 3)));

		mockMvc.perform(get("/api/admin/institutions").with(signedInAs(SIGNED_IN, UserRole.ADMIN)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].kind").value("PUBLIC_BODY"))
				.andExpect(jsonPath("$[0].logoPath").value("/api/public/institutions/" + ID + "/logo?v=1"))
				.andExpect(jsonPath("$[0].isDefault").value(false))
				.andExpect(jsonPath("$[0].programCount").value(3));
	}

	@Test
	void refusesAnUnknownKindOrAnEmptyName() throws Exception {
		mockMvc.perform(post("/api/admin/institutions").contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Bilkent\",\"kind\":\"PLANET\"}")
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/admin/institutions").contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\" \",\"kind\":\"NGO\"}")
				.with(signedInAs(SIGNED_IN, UserRole.ADMIN))).andExpect(status().isBadRequest());

		verifyNoInteractions(institutionService);
	}

	@Test
	void aSignedInNonAdminIsRefusedBeforeTheService() throws Exception {
		mockMvc.perform(get("/api/admin/institutions").with(signedInAs(SIGNED_IN, UserRole.COORDINATOR)))
				.andExpect(status().isForbidden());

		verifyNoInteractions(institutionService);
	}

	@Test
	void refusesACallerWithoutAnAccountSessionWhateverActorItNames() throws Exception {
		mockMvc.perform(post("/api/admin/institutions").contentType(MediaType.APPLICATION_JSON).content(BODY)
				.with(user("test-user").roles("ADMIN")))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(institutionService);
	}
}
