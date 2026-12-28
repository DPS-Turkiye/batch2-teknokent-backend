package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.dto.responses.AdminOverviewResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingFeedbackResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingRatingsResponse;
import com.dps.teknokent.dto.responses.ProgramSessionsResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProgramActivity;

import lombok.RequiredArgsConstructor;

/** Program raporu: the Raporlama numbers for one program. An admin reads any program, a coordinator their own. */
@Service
@RequiredArgsConstructor
public class ProgramReportService {

	private static final int SCALE = 5;
	static final int MAX_FEEDBACK_PAGE_SIZE = 50;
	// Keeps page × size far from an int overflow in the offset.
	static final int MAX_FEEDBACK_PAGE = 10_000;
	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final CoordinatorProgramService programService;
	private final AppUserRepository appUserRepository;
	private final AdminOverviewService adminOverviewService;
	private final ProgramStartupRepository programStartupRepository;
	private final MeetingRepository meetingRepository;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final MentorshipRepository mentorshipRepository;

	@Transactional(readOnly = true)
	public AdminOverviewResponse report(UUID actorId, UUID programId) {
		return adminOverviewService.programReport(programService.requireManagedProgram(actorId, programId));
	}

	/**
	 * The mentees' post-meeting ratings for the program's meetings held since {@code from} (all of them when null).
	 * Numbers only: the free-text note a mentee may leave is never read here. The forms left out of the averages are
	 * counted, so the numbers add up with {@link #meetingFeedback}.
	 */
	@Transactional(readOnly = true)
	public ProgramMeetingRatingsResponse meetingRatings(UUID actorId, UUID programId, LocalDate from) {
		Program program = programService.requireManagedProgram(actorId, programId);
		Instant now = Instant.now();
		List<Meeting> started = startedMeetings(program, from, now);
		List<UUID> held = idsOf(started, MeetingListStatus.HELD, now);
		List<UUID> unconfirmed = idsOf(started, MeetingListStatus.UNCONFIRMED, now);
		return summarize(
				program.getId(),
				held.size(),
				unconfirmed.size(),
				idsOf(started, MeetingListStatus.NO_SHOW, now).size(),
				held.isEmpty() ? List.of() : meetingFeedbackRepository.findByMeetingIdIn(held),
				unconfirmed.isEmpty() ? 0 : meetingFeedbackRepository.countByMeetingIdIn(unconfirmed));
	}

	/**
	 * Who rated whom: every feedback, mentor's and mentees', on the meetings {@link #meetingRatings} counts, newest
	 * meeting first. It carries names and free-text notes, so it is for the program's coordinators and admins only,
	 * and anyone else is refused outright (403) rather than with the report's "can't change this program" 400.
	 */
	@Transactional(readOnly = true)
	public PageResponse<ProgramMeetingFeedbackResponse> meetingFeedback(
			UUID actorId, UUID programId, LocalDate from, int page, int size) {
		Program program = requireFeedbackReader(actorId, programId);
		int safePage = Math.clamp(page, 0, MAX_FEEDBACK_PAGE);
		int safeSize = Math.clamp(size, 1, MAX_FEEDBACK_PAGE_SIZE);
		Instant now = Instant.now();
		List<UUID> held = idsOf(startedMeetings(program, from, now), MeetingListStatus.HELD, now);
		if (held.isEmpty()) {
			return PageResponse.of(List.of(), safePage, safeSize, 0);
		}
		Page<MeetingFeedback> rows = meetingFeedbackRepository.findByMeetingIdIn(held, PageRequest.of(
				safePage, safeSize,
				Sort.by(Sort.Order.desc("meeting.scheduledAt"), Sort.Order.desc("createdAt"), Sort.Order.asc("id"))));
		return PageResponse.from(rows.map(ProgramMeetingFeedbackResponse::from));
	}

	private Program requireFeedbackReader(UUID actorId, UUID programId) {
		try {
			return programService.requireManagedProgram(actorId, programId);
		} catch (InvalidRequestException refused) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					"Only the program's coordinators and admins can read its meeting feedback.");
		}
	}

	/** The program's meetings, whatever their status, that started on or after {@code from} and by {@code now}. */
	private List<Meeting> startedMeetings(Program program, LocalDate from, Instant now) {
		Set<UUID> teams = teamsOf(program);
		Set<UUID> everTeams = withFormerTeams(program, teams);
		if (everTeams.isEmpty()) {
			return List.of();
		}
		Instant since = from == null ? Instant.EPOCH : from.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		List<Meeting> started = meetingRepository.findByOrganizationIdInOrderByScheduledAtDesc(everTeams).stream()
				.filter(meeting -> meeting.getScheduledAt() != null
						&& !meeting.getScheduledAt().isBefore(since)
						&& !meeting.getScheduledAt().isAfter(now))
				.toList();
		return heldHere(program, teams, everTeams, started);
	}

	private static List<UUID> idsOf(List<Meeting> meetings, MeetingListStatus status, Instant now) {
		return withStatus(meetings, status, now).stream().map(Meeting::getId).toList();
	}

	/** The one rule for what counts as held, shared with the meetings list and the official report. */
	private static List<Meeting> withStatus(List<Meeting> meetings, MeetingListStatus status, Instant now) {
		return meetings.stream()
				.filter(meeting -> CoordinatorMeetingService.statusOf(meeting, now) == status)
				.toList();
	}

	/**
	 * Every meeting held in the program, whatever its status: its teams' meetings, and those of teams that left, that
	 * {@link ProgramActivity} places in this program.
	 */
	List<Meeting> meetingsIn(Program program) {
		Set<UUID> teams = teamsOf(program);
		Set<UUID> everTeams = withFormerTeams(program, teams);
		if (everTeams.isEmpty()) {
			return List.of();
		}
		return heldHere(program, teams, everTeams,
				meetingRepository.findByOrganizationIdInOrderByScheduledAtDesc(everTeams));
	}

	/**
	 * The program's teams plus the ones that made a mentorship in it and have since left: an admin moved them to
	 * another program, or a coordinator removed them. Their meetings from this program still count here.
	 */
	private Set<UUID> withFormerTeams(Program program, Set<UUID> teams) {
		Set<UUID> all = new HashSet<>(teams);
		mentorshipRepository.findTeamsWithMentorshipIn(List.of(program.getId()))
				.forEach(team -> all.add(team.getOrganizationId()));
		return all;
	}

	/**
	 * Of these teams' meetings, the ones held in this program. A team can be in several programs and can change
	 * programs, so a meeting of another program's mentorship is left out (see {@link ProgramActivity#countsIn}).
	 */
	private List<Meeting> heldHere(Program program, Set<UUID> teams, Set<UUID> everTeams, List<Meeting> meetings) {
		if (meetings.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<Mentorship>> mentorships = mentorshipRepository.findByOrganizationIdIn(everTeams).stream()
				.collect(Collectors.groupingBy(mentorship -> mentorship.getOrganization().getId()));
		return ProgramActivity.heldIn(program.getId(), meetings, teams, mentorships);
	}

	/**
	 * Sessions per mentor and per team between {@code from} and {@code to}: inclusive days in the app's time zone,
	 * the current month when left out. Held meetings count, and past ones nobody confirmed are counted apart. A group
	 * session (one meeting row per team at the same start) counts once for its mentor.
	 */
	@Transactional(readOnly = true)
	public ProgramSessionsResponse sessions(UUID actorId, UUID programId, LocalDate from, LocalDate to) {
		Program program = programService.requireManagedProgram(actorId, programId);
		LocalDate today = LocalDate.now(MeetingSlotTimes.APP_ZONE);
		LocalDate first = from != null ? from : today.withDayOfMonth(1);
		LocalDate last = to != null ? to : today.with(TemporalAdjusters.lastDayOfMonth());
		if (last.isBefore(first)) {
			throw new InvalidRequestException("The report cannot end before it starts.");
		}
		Set<UUID> teams = teamsOf(program);
		Set<UUID> everTeams = withFormerTeams(program, teams);
		List<Meeting> inRange = everTeams.isEmpty()
				? List.of()
				: heldHere(program, teams, everTeams, meetingRepository
						.findByOrganizationIdInAndScheduledAtGreaterThanEqualAndScheduledAtLessThan(
								everTeams,
								first.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant(),
								last.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant()));
		Instant now = Instant.now();
		List<Meeting> held = withStatus(inRange, MeetingListStatus.HELD, now);
		List<Meeting> unconfirmed = withStatus(inRange, MeetingListStatus.UNCONFIRMED, now);
		Set<UUID> listedTeams = new HashSet<>();
		held.forEach(meeting -> listedTeams.add(meeting.getOrganization().getId()));
		unconfirmed.forEach(meeting -> listedTeams.add(meeting.getOrganization().getId()));
		Map<UUID, String> teamEmails = listedTeams.isEmpty()
				? Map.of()
				: appUserRepository.findByOrganizationIdInOrderByFullNameAsc(listedTeams).stream()
						.collect(Collectors.groupingBy(
								user -> user.getOrganization().getId(),
								Collectors.mapping(AppUser::getEmail, Collectors.joining(", "))));
		return new ProgramSessionsResponse(
				program.getId(),
				first,
				last,
				rows(held.stream().filter(meeting -> meeting.getMentor() != null).toList(),
						unconfirmed.stream().filter(meeting -> meeting.getMentor() != null).toList(),
						meeting -> meeting.getMentor().getId(),
						meeting -> meeting.getMentor().getFullName(),
						meeting -> meeting.getMentor().getEmail()),
				rows(held,
						unconfirmed,
						meeting -> meeting.getOrganization().getId(),
						meeting -> meeting.getOrganization().getName(),
						meeting -> teamEmails.get(meeting.getOrganization().getId())));
	}

	private static List<ProgramSessionsResponse.Row> rows(
			List<Meeting> held,
			List<Meeting> unconfirmed,
			Function<Meeting, UUID> key,
			Function<Meeting, String> name,
			Function<Meeting, String> email) {
		Map<UUID, List<Meeting>> heldBy = held.stream().collect(Collectors.groupingBy(key));
		Map<UUID, List<Meeting>> unconfirmedBy = unconfirmed.stream().collect(Collectors.groupingBy(key));
		Map<UUID, Meeting> anyOf = new LinkedHashMap<>();
		held.forEach(meeting -> anyOf.put(key.apply(meeting), meeting));
		unconfirmed.forEach(meeting -> anyOf.putIfAbsent(key.apply(meeting), meeting));
		List<ProgramSessionsResponse.Row> rows = new ArrayList<>();
		anyOf.forEach((id, any) -> {
			Map<Instant, Integer> slots = new HashMap<>();
			for (Meeting meeting : heldBy.getOrDefault(id, List.of())) {
				int minutes = meeting.getDurationMinutes() == null ? 0 : meeting.getDurationMinutes();
				slots.merge(meeting.getScheduledAt(), minutes, Math::max);
			}
			long days = slots.keySet().stream()
					.map(start -> start.atZone(MeetingSlotTimes.APP_ZONE).toLocalDate())
					.distinct()
					.count();
			int minutes = slots.values().stream().mapToInt(Integer::intValue).sum();
			// A group session one of whose teams is confirmed was held, so its other copies are not waiting.
			long waiting = unconfirmedBy.getOrDefault(id, List.of()).stream()
					.map(Meeting::getScheduledAt)
					.filter(start -> !slots.containsKey(start))
					.distinct()
					.count();
			rows.add(new ProgramSessionsResponse.Row(id, name.apply(any), email.apply(any), slots.size(), minutes,
					(int) days, (int) waiting));
		});
		rows.sort(Comparator.comparing(ProgramSessionsResponse.Row::name, Comparator.nullsLast(TURKISH)));
		return rows;
	}

	/**
	 * The program's startups, and the personal teams of its students: a peer-mentoring student files sessions under a
	 * hidden team of one that never joins the program as a startup, but their sessions count with their own program.
	 */
	private Set<UUID> teamsOf(Program program) {
		Set<UUID> teams = new HashSet<>();
		for (ProgramStartup startup : programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId())) {
			teams.add(startup.getOrganizationId());
		}
		for (AppUser student : appUserRepository.findPersonalTeamStudentsOfProgram(program.getId())) {
			teams.add(student.getOrganization().getId());
		}
		return teams;
	}

	/** {@code feedback} is both sides' forms on the held meetings; only the mentees' are averaged. */
	static ProgramMeetingRatingsResponse summarize(
			UUID programId, int heldMeetings, int unconfirmedMeetings, int noShowMeetings,
			List<MeetingFeedback> feedback, int unconfirmedFeedback) {
		List<MeetingFeedback> fromMentees = feedback.stream()
				.filter(item -> item.side() == MeetingFeedbackSide.MENTEE)
				.toList();
		List<Integer> sums = new ArrayList<>();
		List<Integer> counts = new ArrayList<>();
		List<Integer> distribution = new ArrayList<>(List.of(0, 0, 0, 0, 0));
		Set<UUID> ratedMeetings = new HashSet<>();
		int total = 0;
		int answers = 0;
		for (MeetingFeedback item : fromMentees) {
			ratedMeetings.add(item.getMeeting().getId());
			List<Integer> ratings = item.getRatings();
			for (int question = 0; question < ratings.size(); question++) {
				int rating = ratings.get(question);
				if (rating < 1 || rating > SCALE) {
					continue;
				}
				while (sums.size() <= question) {
					sums.add(0);
					counts.add(0);
				}
				sums.set(question, sums.get(question) + rating);
				counts.set(question, counts.get(question) + 1);
				distribution.set(rating - 1, distribution.get(rating - 1) + 1);
				total += rating;
				answers++;
			}
		}
		List<Double> questionAverages = new ArrayList<>();
		for (int question = 0; question < sums.size(); question++) {
			questionAverages
					.add(counts.get(question) == 0 ? null : round((double) sums.get(question) / counts.get(question)));
		}
		return new ProgramMeetingRatingsResponse(
				programId,
				heldMeetings,
				unconfirmedMeetings,
				noShowMeetings,
				ratedMeetings.size(),
				fromMentees.size(),
				feedback.size() - fromMentees.size(),
				unconfirmedFeedback,
				answers == 0 ? null : round((double) total / answers),
				questionAverages,
				distribution);
	}

	private static double round(double value) {
		return Math.round(value * 10) / 10.0;
	}
}
