package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.DefaultInstitution;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.jayway.jsonpath.JsonPath;

/** The admin's Kurumlar screen end to end: an institution with a program cannot go until the program moves away. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class InstitutionIntegrationTest {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private ProgramRepository programRepository;

	private AppUser admin;
	private Program program;

	@BeforeEach
	void setUp() {
		AppUser user = new AppUser();
		user.setFullName("Yönetici");
		user.setEmail(UUID.randomUUID() + "@admin.test");
		user.setRole(UserRole.ADMIN);
		user.setStatus(UserAccountStatus.APPROVED);
		admin = userRepository.saveAndFlush(user);
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName("Kuluçka 2026");
		created.setCreatedBy(admin.getId());
		created.setCreatedAt(Instant.now());
		created.setStatus(ProgramStatus.ACTIVE);
		program = programRepository.saveAndFlush(created);
	}

	@Test
	void anInstitutionWithAProgramStaysUntilTheProgramMovesAway() throws Exception {
		String body = mockMvc.perform(post("/api/admin/institutions").contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\" Bilkent  Cyberpark \",\"kind\":\"TECHNOPARK\"}")
				.with(authentication(signedIn(admin))))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.name").value("Bilkent Cyberpark"))
				.andExpect(jsonPath("$.isDefault").value(false))
				.andReturn().getResponse().getContentAsString();
		UUID bilkent = UUID.fromString(JsonPath.read(body, "$.id"));

		mockMvc.perform(post("/api/admin/institutions").contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"bilkent cyberpark\",\"kind\":\"UNIVERSITY\"}")
				.with(authentication(signedIn(admin))))
				.andExpect(status().isConflict());

		mockMvc.perform(put("/api/admin/programs/{id}/institution", program.getId())
				.contentType(MediaType.APPLICATION_JSON).content("{\"institutionId\":\"" + bilkent + "\"}")
				.with(authentication(signedIn(admin))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("Bilkent Cyberpark"));
		assertThat(programRepository.findById(program.getId()).orElseThrow().getInstitutionId()).isEqualTo(bilkent);

		mockMvc.perform(get("/api/admin/institutions").with(authentication(signedIn(admin))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].programCount").value(1));
		mockMvc.perform(delete("/api/admin/institutions/{id}", bilkent).with(authentication(signedIn(admin))))
				.andExpect(status().isConflict());

		program.setInstitutionId(DefaultInstitution.ID);
		programRepository.saveAndFlush(program);
		mockMvc.perform(delete("/api/admin/institutions/{id}", bilkent).with(authentication(signedIn(admin))))
				.andExpect(status().isNoContent());
		mockMvc.perform(put("/api/admin/programs/{id}/institution", program.getId())
				.contentType(MediaType.APPLICATION_JSON).content("{\"institutionId\":\"" + bilkent + "\"}")
				.with(authentication(signedIn(admin))))
				.andExpect(status().isNotFound());
	}

	// Signed out, as a mail program asks: a missing logo is 404, never a sign-in wall.
	@Test
	void aLogoIsAskedForWithoutSignIn() throws Exception {
		mockMvc.perform(get("/api/public/institutions/{id}/logo", UUID.randomUUID()))
				.andExpect(status().isNotFound());
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "institution-test-uid"), null,
				List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
	}
}
