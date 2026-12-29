package com.dps.teknokent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.OrganizationProgramsResponse;
import com.dps.teknokent.dto.responses.OrganizationProgramsResponse.OrganizationProgramResponse;
import com.dps.teknokent.dto.responses.OrganizationResponse;
import com.dps.teknokent.dto.responses.ProgramDetailResponse;
import com.dps.teknokent.dto.responses.ProgramInvitationResponse;
import com.dps.teknokent.dto.responses.ProgramMemberSummaryResponse;
import com.dps.teknokent.dto.responses.ProgramMentorResponse;
import com.dps.teknokent.dto.responses.ProgramNameResponse;
import com.dps.teknokent.dto.responses.ProgramResponse;
import com.dps.teknokent.dto.responses.ProgramStartupRosterResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.NotificationRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.ProgramCoordination;
import com.dps.teknokent.util.ProgramDrafts;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ProgramService {

	static final Duration REQUEST_NOTICE_QUIET = Duration.ofDays(1);

	private final ProgramRepository programRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final OrganizationRepository organizationRepository;
	private final AppUserRepository appUserRepository;
	private final DomainLookupService domainLookupService;
	private final NotificationService notificationService;
	private final NotificationRepository notificationRepository;
	private final ProgramEligibilityService programEligibilityService;
	private final EditionService editionService;
	private final InstitutionService institutionService;

	@Transactional
	public ProgramResponse create(UUID actorId, String name) {
		AppUser actor = AdminAccess.requireAdmin(requireActor(actorId));
		String trimmed = TextUtils.trim(name);
		if (trimmed == null || trimmed.isBlank()) {
			throw new InvalidRequestException("A program name is required.");
		}
		Program program = new Program();
		editionService.requireProgramType(program.getProgramType());
		program.setId(UUID.randomUUID());
		program.setName(trimmed);
		program.setCreatedBy(actor.getId());
		program.setCreatedAt(Instant.now());
		program.setStatus(ProgramStatus.DRAFT);
		return toResponse(programRepository.save(program));
	}

	@Transactional
	public ProgramResponse setStatus(UUID actorId, UUID programId, ProgramStatus newStatus) {
		Program program = requireOwnedProgram(actorId, programId);
		if (program.getStatus() == ProgramStatus.DRAFT || newStatus == ProgramStatus.DRAFT) {
			throw new InvalidRequestException("Only an admin launches a draft program.");
		}
		program.setStatus(newStatus);
		return toResponse(programRepository.save(program));
	}

	/**
	 * A coordinator gets the programs they run and an admin every program, each with its whole mentor roster. A
	 * mentor gets every launched program but only their own row in each: the list tells them which programs they
	 * joined or asked to join, never who else did or their e-mails. A program's startups go to a mentor only once
	 * they are in its mentor pool.
	 */
	@Transactional(readOnly = true)
	public List<ProgramResponse> list(UUID actorId) {
		AppUser actor = domainLookupService.requireUser(actorId);
		if (actor.has(UserRole.COORDINATOR) && !actor.has(UserRole.ADMIN)) {
			return toResponses(
					ProgramCoordination.programsOf(actor.getId(), programRepository, programCoordinatorRepository),
					ProgramService::everyRow);
		}
		if (actor.has(UserRole.ADMIN)) {
			return toResponses(programRepository.findAllByOrderByCreatedAtDesc(), ProgramService::everyRow);
		}
		if (actor.has(UserRole.MENTOR)) {
			List<Program> launched = programRepository.findAllByOrderByCreatedAtDesc().stream()
					.filter(program -> program.getStatus() != ProgramStatus.DRAFT)
					.toList();
			return toMentorResponses(launched, actor);
		}
		throw new InvalidRequestException("Only a coordinator or mentor can view programs.");
	}

	/**
	 * Program names only, for the signup picker. Deliberately ungated by role: a
	 * founder choosing their program has no account yet, so there is no role to
	 * check, and a program's name is not sensitive. Nothing else is exposed —
	 * no coordinator, no roster, no startups.
	 */
	@Transactional(readOnly = true)
	public List<ProgramNameResponse> listNames() {
		return programRepository.findAllByOrderByCreatedAtDesc()
				.stream()
				.filter(program -> program.getStatus() == ProgramStatus.ACTIVE)
				.filter(editionService::serves)
				.map(program -> new ProgramNameResponse(program.getId(), program.getName(),
						program.isIndividualMentees()))
				.toList();
	}

	/**
	 * The programs the caller's own organization has been assigned to. Scoped to
	 * that organization rather than the global list, which {@link #list} exposes
	 * to coordinators and mentors only.
	 */
	@Transactional(readOnly = true)
	public OrganizationProgramsResponse listForOrganization(UUID actorId) {
		Organization organization = requireOrganizationOf(actorId);
		List<OrganizationProgramResponse> programs = programStartupRepository
				.findByOrganizationIdOrderByCreatedAtAsc(organization.getId())
				.stream()
				.map(assignment -> requireProgram(assignment.getProgramId()))
				.map(this::toOrganizationProgram)
				.toList();
		return new OrganizationProgramsResponse(programs, organization.getActiveProgramId());
	}

	/**
	 * Chooses which assigned program is active, or clears the choice when
	 * {@code programId} is null. Refuses a program the organization was never
	 * assigned to, so the picker cannot be used to self-enrol.
	 */
	@Transactional
	public OrganizationProgramsResponse setActiveProgram(UUID actorId, UUID programId) {
		Organization organization = requireOrganizationOf(actorId);
		if (programId != null
				&& programStartupRepository
						.findByProgramIdAndOrganizationId(programId, organization.getId())
						.isEmpty()) {
			throw new InvalidRequestException("Your startup has not been added to this program.");
		}
		organization.setActiveProgramId(programId);
		organizationRepository.save(organization);
		return listForOrganization(actorId);
	}

	/** Mentors' e-mails go only to the people running the program; its mentors and startups see names. */
	@Transactional(readOnly = true)
	public ProgramDetailResponse findDetail(UUID actorId, UUID programId) {
		AppUser actor = requireActor(actorId);
		Program program = requireProgram(programId);
		boolean runs = runsProgram(actor, program);
		if (!runs) {
			assertMemberOfProgram(actor, program);
		}
		return toDetailResponse(program, runs);
	}

	@Transactional(readOnly = true)
	public List<ProgramInvitationResponse> listInvitations(UUID actorId) {
		AppUser actor = requireMentor(actorId);
		return programMentorRepository
				.findByMentorIdAndStatusAndInvitedByOrderByCreatedAtDesc(
						actor.getId(),
						ProgramMentorStatus.PENDING,
						ProgramMentorInvitedBy.COORDINATOR)
				.stream()
				.map(this::toInvitation)
				.toList();
	}

	@Transactional
	public ProgramResponse addStartup(UUID actorId, UUID programId, UUID organizationId) {
		Program program = requireOwnedProgram(actorId, programId);
		ProgramDrafts.requireLaunched(program);
		domainLookupService.requireOrganization(organizationId);
		if (programStartupRepository.findByProgramIdAndOrganizationId(program.getId(), organizationId).isPresent()) {
			throw new ConflictException("This startup is already in the program.");
		}
		programEligibilityService.requireTeam(program, organizationId);
		ProgramStartup row = new ProgramStartup();
		row.setId(UUID.randomUUID());
		row.setProgramId(program.getId());
		row.setOrganizationId(organizationId);
		row.setCreatedAt(Instant.now());
		programStartupRepository.save(row);
		return toResponse(program);
	}

	@Transactional
	public ProgramResponse removeStartup(UUID actorId, UUID programId, UUID organizationId) {
		Program program = requireOwnedProgram(actorId, programId);
		ProgramStartup row = programStartupRepository
				.findByProgramIdAndOrganizationId(program.getId(), organizationId)
				.orElseThrow(() -> new ResourceNotFoundException("Startup is not in this program."));
		programStartupRepository.delete(row);
		// Left as the team's choice, the program would still be theirs: its check-in, plan, files and mentors.
		organizationRepository.findById(organizationId)
				.filter(team -> program.getId().equals(team.getActiveProgramId()))
				.ifPresent(team -> {
					team.setActiveProgramId(null);
					organizationRepository.save(team);
				});
		return toResponse(program);
	}

	@Transactional
	public ProgramResponse inviteMentor(UUID actorId, UUID programId, UUID mentorId) {
		Program program = requireOwnedProgram(actorId, programId);
		ProgramDrafts.requireLaunched(program);
		AppUser mentor = requireApprovedMentor(mentorId);
		upsertPending(program.getId(), mentor.getId(), ProgramMentorInvitedBy.COORDINATOR);
		notificationService.createAndMail(
				mentor,
				Texts.get(mentor, "notification.programInvite.title"),
				Texts.get(mentor, "notification.programInvite.body", program.getName()),
				"/mentor-dashboard");
		return toResponse(program);
	}

	@Transactional
	public ProgramResponse requestToJoin(UUID actorId, UUID programId) {
		AppUser mentor = requireMentor(actorId);
		Program program = requireProgram(programId);
		if (!editionService.serves(program)) {
			throw new ResourceNotFoundException("Program not found: " + programId);
		}
		ProgramDrafts.requireLaunched(program);
		if (program.getStatus() != ProgramStatus.ACTIVE) {
			throw new InvalidRequestException(Texts.forRequest("error.programNotOpen"));
		}
		Instant lastDecision = upsertPending(program.getId(), mentor.getId(), ProgramMentorInvitedBy.MENTOR);
		tellRunnersOfJoinRequest(program, mentor, lastDecision);
		return toMentorResponses(List.of(program), mentor).getFirst();
	}

	/**
	 * Each coordinator of the program hears of the mentor's request once. The same mentor's request notice sent
	 * within a day is not sent again, so asking, withdrawing and asking again does not mail them every time. A
	 * decision on the mentor's earlier request or invitation closes that window: a mentor turned down may ask again,
	 * and that is news.
	 */
	public void tellRunnersOfJoinRequest(Program program, AppUser mentor, @Nullable Instant lastDecision) {
		String href = ProgramCoordination.joinRequestHref(program.getId(), mentor.getId());
		Instant dayAgo = Instant.now().minus(REQUEST_NOTICE_QUIET);
		Instant quietSince = lastDecision != null && lastDecision.isAfter(dayAgo) ? lastDecision : dayAgo;
		for (AppUser runner : runnersOf(program)) {
			if (notificationRepository.existsByRecipientIdAndHrefAndCreatedAtAfter(runner.getId(), href, quietSince)) {
				continue;
			}
			notificationService.createAndMail(runner, Texts.get(runner, "notification.joinRequest.title"),
					Texts.get(runner, "notification.joinRequest.body", mentor.getFullName(), program.getName()), href);
		}
	}

	@Transactional
	public ProgramInvitationResponse decideInvitation(UUID actorId, UUID programId, boolean accepted) {
		AppUser mentor = requireMentor(actorId);
		ProgramMentor membership = programMentorRepository
				.findByProgramIdAndMentorId(programId, mentor.getId())
				.orElseThrow(() -> new ResourceNotFoundException("Program invitation not found."));
		if (membership.getStatus() != ProgramMentorStatus.PENDING
				|| membership.getInvitedBy() != ProgramMentorInvitedBy.COORDINATOR) {
			throw new InvalidRequestException("This invitation cannot be decided.");
		}
		applyDecision(membership, accepted);
		for (AppUser runner : runnersOf(requireProgram(programId))) {
			notificationService.createAndMail(
					runner,
					Texts.get(runner, "notification.inviteAnswered.title"),
					Texts.get(runner,
							accepted ? "notification.inviteAccepted.body" : "notification.inviteDeclined.body",
							mentor.getFullName()),
					ProgramCoordination.mentorsHref(programId));
		}
		return toInvitation(membership);
	}

	/**
	 * Decides a mentor's request once the caller's right to the program was checked (coordinator or admin). Its one
	 * caller, MentorPoolService#decide, holds the mentor's row lock and settles their account with it.
	 */
	@Transactional
	public void settleMentorRequest(Program program, UUID mentorId, boolean accepted) {
		ProgramMentor membership = programMentorRepository
				.findByProgramIdAndMentorId(program.getId(), mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor request not found."));
		if (membership.getStatus() != ProgramMentorStatus.PENDING
				|| membership.getInvitedBy() != ProgramMentorInvitedBy.MENTOR) {
			throw new InvalidRequestException("This mentor request cannot be decided.");
		}
		applyDecision(membership, accepted);
		AppUser applicant = domainLookupService.requireUser(mentorId);
		notificationService.createAndMail(
				applicant,
				Texts.get(applicant, "notification.joinRequestAnswered.title"),
				Texts.get(applicant,
						accepted ? "notification.joinRequestAccepted.body" : "notification.joinRequestDeclined.body",
						program.getName()),
				"/mentor-dashboard");
	}

	/** Opens a pending row and returns when the row it reopened was last decided, or null for a new row. */
	private @Nullable Instant upsertPending(UUID programId, UUID mentorId, ProgramMentorInvitedBy invitedBy) {
		programEligibilityService.requireMentor(programId, domainLookupService.requireUser(mentorId));
		// Locked, so parallel requests on a decided row cannot each reopen it and each tell the coordinators.
		Optional<ProgramMentor> found = programMentorRepository.findByProgramIdAndMentorIdForUpdate(programId,
				mentorId);
		if (found.isEmpty()) {
			ProgramMentor membership = new ProgramMentor();
			membership.setId(UUID.randomUUID());
			membership.setProgramId(programId);
			membership.setMentorId(mentorId);
			membership.setStatus(ProgramMentorStatus.PENDING);
			membership.setInvitedBy(invitedBy);
			membership.setCreatedAt(Instant.now());
			programMentorRepository.save(membership);
			return null;
		}
		ProgramMentor existing = found.get();
		if (existing.getStatus() == ProgramMentorStatus.ACCEPTED) {
			throw new ConflictException("This mentor is already in the program.");
		}
		if (existing.getStatus() == ProgramMentorStatus.PENDING) {
			throw new ConflictException("A pending request already exists for this mentor.");
		}
		Instant lastDecision = existing.getDecidedAt();
		existing.setStatus(ProgramMentorStatus.PENDING);
		existing.setInvitedBy(invitedBy);
		existing.setCreatedAt(Instant.now());
		existing.setDecidedAt(null);
		programMentorRepository.save(existing);
		return lastDecision;
	}

	private void applyDecision(ProgramMentor membership, boolean accepted) {
		if (accepted) {
			programEligibilityService.requireMentor(membership.getProgramId(),
					domainLookupService.requireUser(membership.getMentorId()));
		}
		membership.setStatus(accepted ? ProgramMentorStatus.ACCEPTED : ProgramMentorStatus.REJECTED);
		membership.setDecidedAt(Instant.now());
		programMentorRepository.save(membership);
	}

	private AppUser requireCoordinator(UUID actorId) {
		AppUser actor = requireActor(actorId);
		if (!actor.has(UserRole.COORDINATOR)) {
			throw new InvalidRequestException("Only a coordinator can manage programs.");
		}
		return actor;
	}

	private AppUser requireMentor(UUID actorId) {
		AppUser actor = requireActor(actorId);
		if (!actor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("Only a mentor can do this.");
		}
		return actor;
	}

	private AppUser requireApprovedMentor(UUID mentorId) {
		AppUser mentor = domainLookupService.requireUser(mentorId);
		if (!mentor.has(UserRole.MENTOR)) {
			throw new InvalidRequestException("The selected user is not a mentor.");
		}
		if (mentor.getStatus() != UserAccountStatus.APPROVED) {
			throw new InvalidRequestException("Only an approved mentor can join a program.");
		}
		return mentor;
	}

	private AppUser requireActor(UUID actorId) {
		if (actorId == null) {
			throw new InvalidRequestException("A signed-in user is required.");
		}
		return domainLookupService.requireUser(actorId);
	}

	private Program requireProgram(UUID programId) {
		return programRepository.findById(programId)
				.orElseThrow(() -> new ResourceNotFoundException("Program not found: " + programId));
	}

	private Program requireOwnedProgram(UUID actorId, UUID programId) {
		AppUser actor = requireCoordinator(actorId);
		Program program = requireProgram(programId);
		if (!ProgramCoordination.coordinates(program, actor.getId(), programCoordinatorRepository)) {
			throw new InvalidRequestException("Only the program coordinator can change this program.");
		}
		return program;
	}

	private Organization requireOrganizationOf(UUID actorId) {
		AppUser actor = requireActor(actorId);
		Organization organization = actor.getOrganization();
		if (organization == null) {
			throw new InvalidRequestException("Only a startup member can view their programs.");
		}
		return organization;
	}

	private boolean runsProgram(AppUser actor, Program program) {
		return actor.has(UserRole.ADMIN)
				|| (actor.has(UserRole.COORDINATOR)
						&& ProgramCoordination.coordinates(program, actor.getId(), programCoordinatorRepository));
	}

	private void assertMemberOfProgram(AppUser actor, Program program) {
		if (actor.has(UserRole.MENTOR)
				&& programMentorRepository
						.findByProgramIdAndMentorId(program.getId(), actor.getId())
						.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
						.isPresent()) {
			return;
		}
		if (actor.getOrganization() != null
				&& programStartupRepository
						.findByProgramIdAndOrganizationId(program.getId(), actor.getOrganization().getId())
						.isPresent()) {
			return;
		}
		throw new InvalidRequestException("You are not a member of this program.");
	}

	private ProgramDetailResponse toDetailResponse(Program program, boolean withEmails) {
		List<ProgramStartup> rows = programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId());
		List<ProgramMentor> accepted = programMentorRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())
				.stream()
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.toList();
		List<UUID> organizationIds = rows.stream().map(ProgramStartup::getOrganizationId).toList();
		Map<UUID, Organization> organizations = organizationsById(organizationIds);
		Map<UUID, List<AppUser>> membersByOrganization = organizationIds.isEmpty()
				? Map.of()
				: appUserRepository.findByOrganizationIdInOrderByFullNameAsc(organizationIds).stream()
						.collect(Collectors.groupingBy(user -> user.getOrganization().getId()));
		Map<UUID, AppUser> users = usersById(accepted.stream().map(ProgramMentor::getMentorId).toList());
		AppUser coordinator = leadOf(program);
		// An archived startup keeps its program row for history but is no longer one of the program's teams.
		List<ProgramStartupRosterResponse> startups = rows.stream()
				.map(row -> require(organizations, row.getOrganizationId(), "Organization"))
				.filter(organization -> !organization.isArchived())
				.map(organization -> {
					List<ProgramMemberSummaryResponse> members = membersByOrganization
							.getOrDefault(organization.getId(), List.of())
							.stream()
							.map(user -> new ProgramMemberSummaryResponse(
									user.getId(),
									user.getFullName(),
									user.getJobTitle(),
									organization.getFounder() != null
											&& organization.getFounder().getId().equals(user.getId())))
							.toList();
					return new ProgramStartupRosterResponse(
							organization.getId(),
							organization.getName(),
							organization.getDescription(),
							members);
				})
				.toList();
		List<ProgramMentorResponse> mentors = accepted.stream()
				.map(membership -> toMentorResponse(
						membership, require(users, membership.getMentorId(), "User"), withEmails))
				.toList();
		return new ProgramDetailResponse(
				program.getId(),
				program.getName(),
				coordinator.getId(),
				coordinator.getFullName(),
				program.getCreatedAt(),
				startups,
				mentors,
				institutionService.ofPrograms(List.of(program)).get(program.getId()));
	}

	private OrganizationProgramResponse toOrganizationProgram(Program program) {
		AppUser coordinator = leadOf(program);
		return new OrganizationProgramResponse(program.getId(), program.getName(), coordinator.getFullName(),
				program.isIndividualMentees(), program.getStatus());
	}

	/** For the people running the program: the whole mentor roster. */
	private ProgramResponse toResponse(Program program) {
		return toResponses(List.of(program), ProgramService::everyRow).getFirst();
	}

	private static boolean everyRow(ProgramMentor membership) {
		return true;
	}

	private static Predicate<ProgramMentor> rowOf(AppUser mentor) {
		return membership -> membership.getMentorId().equals(mentor.getId());
	}

	/** For a mentor: their own row, and the startups only of the programs whose pool they are in. */
	private List<ProgramResponse> toMentorResponses(List<Program> programs, AppUser mentor) {
		Set<UUID> pools = programMentorRepository
				.findByMentorIdAndStatusOrderByCreatedAtDesc(mentor.getId(), ProgramMentorStatus.ACCEPTED).stream()
				.map(ProgramMentor::getProgramId)
				.collect(Collectors.toSet());
		return toResponses(programs, rowOf(mentor), pools::contains);
	}

	private List<ProgramResponse> toResponses(List<Program> programs, Predicate<ProgramMentor> shown) {
		return toResponses(programs, shown, programId -> true);
	}

	/**
	 * One query per table for the whole list, not one per startup and mentor of every program. {@code shown} picks
	 * the program-mentor rows the caller may see, {@code startupsShown} the programs whose startups they may see.
	 */
	private List<ProgramResponse> toResponses(
			List<Program> programs,
			Predicate<ProgramMentor> shown,
			Predicate<UUID> startupsShown) {
		if (programs.isEmpty()) {
			return List.of();
		}
		List<UUID> programIds = programs.stream().map(Program::getId).toList();
		Map<UUID, List<ProgramMentor>> mentorRows = programMentorRepository
				.findByProgramIdInOrderByCreatedAtAsc(programIds).stream()
				.filter(shown)
				.collect(Collectors.groupingBy(ProgramMentor::getProgramId));
		List<UUID> withStartups = programIds.stream().filter(startupsShown).toList();
		Map<UUID, List<ProgramStartup>> startupRows = withStartups.isEmpty()
				? Map.of()
				: programStartupRepository.findByProgramIdInOrderByCreatedAtAsc(withStartups).stream()
						.collect(Collectors.groupingBy(ProgramStartup::getProgramId));
		Map<UUID, Organization> organizations = organizationsById(startupRows.values().stream()
				.flatMap(List::stream)
				.map(ProgramStartup::getOrganizationId)
				.toList());
		Map<UUID, AppUser> users = usersById(
				mentorRows.values().stream().flatMap(List::stream).map(ProgramMentor::getMentorId).toList());
		Map<UUID, List<AppUser>> runners = ProgramCoordination.runners(
				programs, programCoordinatorRepository, appUserRepository);
		return programs.stream()
				.map(program -> {
					AppUser coordinator = leadOf(program, runners);
					List<OrganizationResponse> startups = startupRows.getOrDefault(program.getId(), List.of()).stream()
							.map(row -> require(organizations, row.getOrganizationId(), "Organization"))
							.filter(organization -> !organization.isArchived())
							.map(OrganizationResponse::fromEntity)
							.toList();
					List<ProgramMentorResponse> mentors = mentorRows.getOrDefault(program.getId(), List.of()).stream()
							.map(membership -> toMentorResponse(
									membership, require(users, membership.getMentorId(), "User"), true))
							.toList();
					return new ProgramResponse(
							program.getId(),
							program.getName(),
							coordinator.getId(),
							coordinator.getFullName(),
							program.getCreatedAt(),
							program.getStatus(),
							startups,
							mentors);
				})
				.toList();
	}

	private List<AppUser> runnersOf(Program program) {
		return ProgramCoordination.runners(program, programCoordinatorRepository, appUserRepository);
	}

	/** The coordinator a program names; the creator only while nobody else runs it. */
	private AppUser leadOf(Program program) {
		return leadOf(program, Map.of(program.getId(), runnersOf(program)));
	}

	private AppUser leadOf(Program program, Map<UUID, List<AppUser>> runners) {
		List<AppUser> running = runners.getOrDefault(program.getId(), List.of());
		return running.isEmpty() ? domainLookupService.requireUser(program.getCreatedBy()) : running.get(0);
	}

	private Map<UUID, AppUser> usersById(Collection<UUID> ids) {
		return appUserRepository.findAllById(Set.copyOf(ids)).stream()
				.collect(Collectors.toMap(AppUser::getId, Function.identity()));
	}

	private Map<UUID, Organization> organizationsById(Collection<UUID> ids) {
		return organizationRepository.findAllById(Set.copyOf(ids)).stream()
				.collect(Collectors.toMap(Organization::getId, Function.identity()));
	}

	/** Same 404 as {@link DomainLookupService} when a referenced row is gone. */
	private static <T> T require(Map<UUID, T> rows, UUID id, String kind) {
		T row = rows.get(id);
		if (row == null) {
			throw new ResourceNotFoundException(kind + " not found: " + id);
		}
		return row;
	}

	private ProgramMentorResponse toMentorResponse(ProgramMentor membership, AppUser mentor, boolean withEmail) {
		return new ProgramMentorResponse(
				mentor.getId(),
				mentor.getFullName(),
				withEmail ? mentor.getEmail() : null,
				membership.getStatus(),
				membership.getInvitedBy(),
				membership.getCreatedAt(),
				membership.getRole());
	}

	private ProgramInvitationResponse toInvitation(ProgramMentor membership) {
		Program program = requireProgram(membership.getProgramId());
		AppUser coordinator = leadOf(program);
		return new ProgramInvitationResponse(
				program.getId(),
				program.getName(),
				coordinator.getId(),
				coordinator.getFullName(),
				membership.getCreatedAt());
	}
}
