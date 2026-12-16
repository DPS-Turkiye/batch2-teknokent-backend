package com.dps.teknokent.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.dps.teknokent.config.SecurityConfig;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.service.InstitutionService;

@WebMvcTest(InstitutionLogoController.class)
@Import(SecurityConfig.class)
class InstitutionLogoControllerTest {

	private static final UUID ID = UUID.fromString("40000000-0000-0000-0000-000000000165");
	private static final String VERSION = "40000000-0000-0000-0000-0000000001a1";

	@Autowired
	private MockMvc mockMvc;
	@MockitoBean
	private InstitutionService institutionService;

	// Mail programs fetch it with no session at all.
	@Test
	void servesTheLogoWithoutSignInAsAnImageOnly() throws Exception {
		byte[] png = { (byte) 0x89, 'P', 'N', 'G' };
		when(institutionService.logo(ID)).thenReturn(new InstitutionService.Logo(VERSION, "image/png", png));

		mockMvc.perform(get("/api/public/institutions/{id}/logo", ID).param("v", "anything"))
				.andExpect(status().isOk())
				.andExpect(content().contentType("image/png"))
				.andExpect(content().bytes(png))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"))
				.andExpect(header().string("Cache-Control", "max-age=86400, public"))
				.andExpect(header().string("ETag", "\"" + VERSION + "\""));
	}

	@Test
	void aCacheThatHoldsTheLogoGetsNotModifiedAndNoBytes() throws Exception {
		when(institutionService.logo(ID))
				.thenReturn(new InstitutionService.Logo(VERSION, "image/png", new byte[] { (byte) 0x89, 'P' }));

		mockMvc.perform(get("/api/public/institutions/{id}/logo", ID).header("If-None-Match", "\"" + VERSION + "\""))
				.andExpect(status().isNotModified())
				.andExpect(content().bytes(new byte[0]));
	}

	@Test
	void aStoredTypeOtherThanAnImageIsSentAsPlainBytes() throws Exception {
		when(institutionService.logo(ID))
				.thenReturn(new InstitutionService.Logo(VERSION, "text/html", new byte[] { '<' }));

		mockMvc.perform(get("/api/public/institutions/{id}/logo", ID))
				.andExpect(status().isOk())
				.andExpect(content().contentType("application/octet-stream"));
	}

	@Test
	void anInstitutionWithoutALogoIsNotFound() throws Exception {
		when(institutionService.logo(ID)).thenThrow(new ResourceNotFoundException("Logo not found"));

		mockMvc.perform(get("/api/public/institutions/{id}/logo", ID)).andExpect(status().isNotFound());
	}

	// The open door is the logo alone, and only for reading.
	@Test
	void nothingElseUnderThePublicPathIsOpen() throws Exception {
		mockMvc.perform(post("/api/public/institutions/{id}/logo", ID)).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/public/institutions/{id}", ID)).andExpect(status().isUnauthorized());
	}
}
