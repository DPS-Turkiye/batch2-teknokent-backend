package com.dps.teknokent.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.dps.teknokent.domain.EmailSuppressionReason;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.EmailDomains;

import lombok.RequiredArgsConstructor;

/**
 * Who hears that a mentor opened new hours: the mentees who could send this mentor a request today, by the rules of
 * {@link MentorshipRequestService#create}, and nobody else. A mentor who takes no new startups in a program (at
 * their limit, or paused) is not announced there, not even to the teams they already work with.
 */
@Component
@RequiredArgsConstructor
class MentorHoursAudience {

	private final ProgramMentorRepository programMentorRepository;
	private final ProgramRepository programRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final OrganizationRepository organizationRepository;
	private final AppUserRepository appUserRepository;
	private final MenteeProgramService menteeProgramService;
	private final MentorIntakeService mentorIntakeService;
	private final EmailSuppressionService suppressionService;

	/** Each person once: a person has one team, and a team works in one program at a time. */
	List<AppUser> of(AppUser mentor, LocalDate today) {
		if (mentor.getStatus() != UserAccountStatus.APPROVED || !mentor.has(UserRole.MENTOR)) {
			return List.of();
		}
		Set<UUID> programIds = openPrograms(mentor.getId(), today);
		if (programIds.isEmpty()) {
			return List.of();
		}
		Set<UUID> teamIds = teamsWorkingIn(programIds);
		if (teamIds.isEmpty()) {
			return List.of();
		}
		List<AppUser> mentees = appUserRepository.findByOrganizationIdInOrderByFullNameAsc(teamIds).stream()
				.filter(person -> person.getStatus() == UserAccountStatus.APPROVED && person.has(UserRole.MENTEE))
				.filter(person -> !person.has(UserRole.ADMIN) && !person.has(UserRole.COORDINATOR))
				.filter(person -> !person.getId().equals(mentor.getId()))
				.toList();
		Map<String, EmailSuppressionReason> suppressed = suppressionService.reasonsFor(
				mentees.stream().map(person -> EmailDomains.normalizeEmail(person.getEmail())).toList());
		return mentees.stream()
				.filter(person -> !suppressed.containsKey(EmailDomains.normalizeEmail(person.getEmail())))
				.toList();
	}

	private Set<UUID> openPrograms(UUID mentorId, LocalDate today) {
		List<UUID> accepted = programMentorRepository
				.findByMentorIdAndStatusOrderByCreatedAtDesc(mentorId, ProgramMentorStatus.ACCEPTED).stream()
				.map(ProgramMentor::getProgramId)
				.toList();
		return programRepository.findAllById(accepted).stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE
						&& program.getProgramType() == ProgramType.STARTUP_MENTORING)
				// A program past its last day may still be marked active.
				.filter(program -> program.getEndDate() == null || !program.getEndDate().isBefore(today))
				.map(Program::getId)
				.filter(programId -> mentorIntakeService.takesNewStartups(mentorId, programId))
				.collect(Collectors.toSet());
	}

	/** A team in several programs asks only the mentors of the one it works in, so only that one counts. */
	private Set<UUID> teamsWorkingIn(Set<UUID> programIds) {
		Set<UUID> joined = programStartupRepository.findByProgramIdIn(programIds).stream()
				.map(ProgramStartup::getOrganizationId)
				.collect(Collectors.toSet());
		return organizationRepository.findAllById(joined).stream()
				.filter(Organization::isApprovedForProgram)
				.filter(team -> menteeProgramService.programOf(team).filter(programIds::contains).isPresent())
				.map(Organization::getId)
				.collect(Collectors.toSet());
	}
}
