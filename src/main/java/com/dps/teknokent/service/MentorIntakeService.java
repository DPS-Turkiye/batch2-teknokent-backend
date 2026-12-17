package com.dps.teknokent.service;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MentorRequestBlock;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.responses.MeetingsFullResponse;
import com.dps.teknokent.dto.responses.MentorProfileResponse;
import com.dps.teknokent.dto.responses.MentorRequestPauseResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MentorProfileRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * Whether a mentor can take a new request from a startup. One who paused new requests, or is at their limit,
 * takes none from a startup they do not work with yet; one they already work with can always ask again. Requests
 * already sent, the mentor's answer to them and a coordinator's match are not affected.
 *
 * <p>
 * The limit is the mentor's own, else the default of the asking startup's program, the rule the coordinator's
 * Mentor Havuzu shows. A mentor without a limit of their own has none for a startup outside every program.
 */
@Service
@RequiredArgsConstructor
public class MentorIntakeService {

	private static final Set<MentorshipStatus> ONGOING = EnumSet.of(
			MentorshipStatus.PLANNED, MentorshipStatus.ACTIVE, MentorshipStatus.PAUSED);

	private final DomainLookupService domainLookupService;
	private final MenteeProgramService menteeProgramService;
	private final CoordinatorProgramService coordinatorProgramService;
	private final ProgramRepository programRepository;
	private final MentorProfileRepository mentorProfileRepository;
	private final MentorshipRepository mentorshipRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MentorMeetingCapService mentorMeetingCapService;

	/**
	 * {@code mentors} as {@code actorId} may ask them: for a mentee, each one that would refuse their startup's
	 * request says why, and each whose week or month of meetings is full says when they meet again. Anyone else does
	 * not send requests, so nothing is marked for them.
	 */
	@Transactional(readOnly = true)
	public List<MentorProfileResponse> markedFor(UUID actorId, List<MentorProfileResponse> mentors) {
		if (mentors.isEmpty()) {
			return mentors;
		}
		AppUser actor = domainLookupService.requireUser(actorId);
		if (!actor.has(UserRole.MENTEE)) {
			return mentors;
		}
		List<UUID> mentorIds = mentors.stream().map(MentorProfileResponse::id).toList();
		// The meeting cap holds for every startup and student alike.
		Map<UUID, MeetingsFullResponse> full = mentorMeetingCapService.fullNowForStartups(mentorIds);
		// A student in an individual program asks for their personal team, which may not exist before the first
		// request.
		Map<UUID, MentorRequestBlock> blocks = actor.getOrganization() == null
				&& menteeProgramService.inIndividualProgram(actor)
						? Map.of()
						: blocks(actor.getOrganization(), menteeProgramService.programOf(actor), mentorIds);
		return mentors.stream()
				.map(mentor -> mentor.withRequestBlock(blocks.get(mentor.id()))
						.withMeetingsFull(full.get(mentor.id())))
				.toList();
	}

	@Transactional(readOnly = true)
	public MentorProfileResponse markedFor(UUID actorId, MentorProfileResponse mentor) {
		return markedFor(actorId, List.of(mentor)).getFirst();
	}

	@Transactional(readOnly = true)
	public MentorRequestPauseResponse findPause(UUID mentorId) {
		return new MentorRequestPauseResponse(requireProfile(mentorId).isRequestsPaused());
	}

	/** Turns the mentor's new requests off or back on; nothing turns them back on by itself. */
	@Transactional
	public MentorRequestPauseResponse updatePause(UUID mentorId, boolean paused) {
		MentorProfile profile = requireProfile(mentorId);
		profile.setRequestsPaused(paused);
		return new MentorRequestPauseResponse(mentorProfileRepository.save(profile).isRequestsPaused());
	}

	private MentorProfile requireProfile(UUID mentorId) {
		return mentorProfileRepository.findOneById(mentorId)
				.orElseThrow(() -> new ResourceNotFoundException("Mentor profile not found: " + mentorId));
	}

	/** Refuses a request the mentor takes no more of, with a reason the web app can tell apart. */
	@Transactional(readOnly = true)
	public void requireOpen(UUID mentorId, Organization startup, Optional<UUID> programId) {
		MentorRequestBlock block = blocks(startup, programId, List.of(mentorId)).get(mentorId);
		if (block != null) {
			throw new ConflictException(Texts.forRequest(block.messageKey()), block.errorCode());
		}
	}

	/** Whether a startup of the program that does not work with the mentor yet could ask them now. */
	@Transactional(readOnly = true)
	public boolean takesNewStartups(UUID mentorId, UUID programId) {
		return blocks(null, Optional.of(programId), List.of(mentorId)).isEmpty();
	}

	/** The mentors that take no new request from {@code startup}, which is null for someone without one yet. */
	private Map<UUID, MentorRequestBlock> blocks(@Nullable Organization startup, Optional<UUID> programId,
			Collection<UUID> mentorIds) {
		// A student's personal team is not a startup: this rule and its limit are about startups.
		if (startup != null && startup.isPersonal()) {
			return Map.of();
		}
		Integer programLimit = programId.flatMap(programRepository::findById)
				.map(Program::getDefaultMentorCapacity)
				.orElse(null);
		Map<UUID, MentorProfile> profiles = mentorProfileRepository.findAllById(mentorIds).stream()
				.collect(Collectors.toMap(MentorProfile::getId, Function.identity()));
		Map<UUID, Set<UUID>> teams = coordinatorProgramService.mentorTeams(mentorIds);
		Set<UUID> workingWith = startup == null ? Set.of() : workingWith(startup.getId(), programId.isPresent());

		Map<UUID, MentorRequestBlock> blocks = new HashMap<>();
		for (UUID mentorId : mentorIds) {
			Set<UUID> current = teams.getOrDefault(mentorId, Set.of());
			if (startup != null && (current.contains(startup.getId()) || workingWith.contains(mentorId))) {
				continue;
			}
			MentorProfile profile = profiles.get(mentorId);
			Integer ownLimit = profile == null ? null : profile.getMenteeCapacity();
			Integer limit = ownLimit == null ? programLimit : ownLimit;
			if (profile != null && profile.isRequestsPaused()) {
				blocks.put(mentorId, MentorRequestBlock.PAUSED);
			} else if (limit != null && current.size() >= limit) {
				blocks.put(mentorId, MentorRequestBlock.FULL);
			}
		}
		return blocks;
	}

	/**
	 * The mentors {@code startupId} works with in a way the limit does not count: a paused mentorship, and for a
	 * startup outside every program an accepted request.
	 */
	private Set<UUID> workingWith(UUID startupId, boolean inProgram) {
		Set<UUID> mentorIds = new HashSet<>();
		mentorshipRepository.findByOrganizationIdIn(List.of(startupId)).stream()
				.filter(mentorship -> ONGOING.contains(mentorship.getStatus()))
				.forEach(mentorship -> mentorIds.add(mentorship.getMentor().getId()));
		if (!inProgram) {
			mentorshipRequestRepository
					.findByOrganizationIdInAndStatus(List.of(startupId), MentorshipRequestStatus.ACCEPTED)
					.forEach(request -> mentorIds.add(request.getMentor().getId()));
		}
		return mentorIds;
	}
}
