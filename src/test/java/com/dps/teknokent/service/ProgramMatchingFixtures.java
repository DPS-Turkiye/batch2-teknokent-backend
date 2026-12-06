package com.dps.teknokent.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;

/** The program, teams and people the matching tests share. */
final class ProgramMatchingFixtures {

	static final UUID PROGRAM_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

	private ProgramMatchingFixtures() {
	}

	static Program program() {
		Program program = new Program();
		program.setId(PROGRAM_ID);
		program.setName("METU Stars 2026");
		program.setDefaultMentorCapacity(4);
		return program;
	}

	static Organization team(String name, List<String> supportAreas) {
		Organization team = new Organization();
		team.setId(UUID.randomUUID());
		team.setName(name);
		team.setSupportAreas(new ArrayList<>(supportAreas));
		return team;
	}

	static ProgramStartup startup(Organization team, int daysAgo) {
		ProgramStartup startup = new ProgramStartup();
		startup.setId(UUID.randomUUID());
		startup.setProgramId(PROGRAM_ID);
		startup.setOrganizationId(team.getId());
		startup.setCreatedAt(Instant.now().minus(daysAgo, ChronoUnit.DAYS));
		return startup;
	}

	static AppUser mentor(String name) {
		return user(name, UserRole.MENTOR);
	}

	static AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setRole(role);
		return user;
	}
}
