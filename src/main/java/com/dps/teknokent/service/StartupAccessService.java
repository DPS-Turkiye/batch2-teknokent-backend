package com.dps.teknokent.service;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.ProgramCoordination;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Who may see a startup's own data from outside its team. Admins are global; a coordinator is staff only for the
 * startups in a program they run (created or were added to), never for every startup on the platform.
 */
@Service
@RequiredArgsConstructor
public class StartupAccessService {

	private final DomainLookupService domainLookupService;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorshipRepository mentorshipRepository;
	private final ProgramMentorRepository programMentorRepository;

	/** Whether the user holds the coordinator permission and runs a program the startup is in. */
	@Transactional(readOnly = true)
	public boolean coordinates(AppUser actor, UUID organizationId) {
		if (organizationId == null || !actor.has(UserRole.COORDINATOR)) {
			return false;
		}
		return ProgramCoordination.coordinatesStartup(organizationId, actor.getId(), programStartupRepository,
				programRepository, programCoordinatorRepository);
	}

	/** A member of the startup, an admin, or a coordinator of its program. */
	@Transactional(readOnly = true)
	public boolean isTeamOrStaff(AppUser actor, UUID organizationId) {
		boolean teamMember = organizationId != null && actor.getOrganization() != null
				&& organizationId.equals(actor.getOrganization().getId());
		return teamMember || isStaff(actor, organizationId);
	}

	/** An admin, or a coordinator of the startup's program. */
	@Transactional(readOnly = true)
	public boolean isStaff(AppUser actor, UUID organizationId) {
		return actor.has(UserRole.ADMIN) || coordinates(actor, organizationId);
	}

	/** {@link #isTeamOrStaff}, or 403. */
	@Transactional(readOnly = true)
	public AppUser requireTeamOrStaff(UUID actorId, UUID organizationId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!isTeamOrStaff(actor, organizationId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.startupTeamOnly"));
		}
		return actor;
	}

	/**
	 * A mentor working with the startup: a live request (a pending one too, the mentor reads the startup to decide
	 * on it), a mentorship that has not ended, or the mentor pool of a program the startup is in. The same reach as
	 * the startup's files.
	 */
	@Transactional(readOnly = true)
	public boolean mentors(AppUser actor, UUID organizationId) {
		if (organizationId == null || !actor.has(UserRole.MENTOR)) {
			return false;
		}
		return mentorshipRequestRepository.existsByMentorIdAndOrganizationIdAndStatusIn(actor.getId(),
				organizationId, PersonAccessService.LIVE_REQUESTS)
				|| mentorshipRepository.existsByMentorIdAndOrganizationIdAndStatusIn(actor.getId(), organizationId,
						PersonAccessService.ONGOING_MENTORSHIPS)
				|| programMentorRepository.countAcceptedForOrganization(actor.getId(), organizationId,
						ProgramMentorStatus.ACCEPTED) > 0;
	}

	/**
	 * The startups a non-admin may list (an admin lists every one): those in the programs a coordinator runs, the same
	 * programs as {@link CoordinatorProgramService#managedPrograms}, and the ones {@link #mentors} lets a mentor read.
	 */
	@Transactional(readOnly = true)
	public Set<UUID> listableStartupIds(AppUser actor) {
		Set<UUID> programIds = new HashSet<>();
		Set<UUID> startupIds = new HashSet<>();
		if (actor.has(UserRole.COORDINATOR)) {
			ProgramCoordination.programsOf(actor.getId(), programRepository, programCoordinatorRepository).stream()
					.map(Program::getId)
					.forEach(programIds::add);
		}
		if (actor.has(UserRole.MENTOR)) {
			programMentorRepository
					.findByMentorIdAndStatusOrderByCreatedAtDesc(actor.getId(), ProgramMentorStatus.ACCEPTED).stream()
					.map(ProgramMentor::getProgramId)
					.forEach(programIds::add);
			startupIds.addAll(mentorshipRequestRepository.findOrganizationIdsByMentorIdAndStatusIn(actor.getId(),
					PersonAccessService.LIVE_REQUESTS));
			startupIds.addAll(mentorshipRepository.findOrganizationIdsByMentorIdAndStatusIn(actor.getId(),
					PersonAccessService.ONGOING_MENTORSHIPS));
		}
		if (!programIds.isEmpty()) {
			programStartupRepository.findByProgramIdIn(programIds).stream()
					.map(ProgramStartup::getOrganizationId)
					.forEach(startupIds::add);
		}
		return startupIds;
	}

	/**
	 * The startup's profile and team list: {@link #isTeamOrStaff}, or an approved mentor working with it
	 * ({@link #mentors}); 403 for anyone else.
	 */
	@Transactional(readOnly = true)
	public AppUser requireTeamStaffOrMentor(UUID actorId, UUID organizationId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		boolean mentor = actor.getStatus() == UserAccountStatus.APPROVED && mentors(actor, organizationId);
		if (!mentor && !isTeamOrStaff(actor, organizationId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					Texts.forRequest("error.startupTeamOrMentorsOnly"));
		}
		return actor;
	}
}
