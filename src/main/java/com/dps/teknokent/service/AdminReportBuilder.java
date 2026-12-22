package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.MeetingFeedbackAnswers;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.ProgramAssignmentSubmissionState;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.StartupMaturity;
import com.dps.teknokent.dto.responses.ProgramAttendanceReportResponse;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingFeedback;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramAssignment;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramMentorLabelAssignment;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramAssignmentRepository;
import com.dps.teknokent.repository.ProgramMentorLabelAssignmentRepository;
import com.dps.teknokent.repository.ProgramMentorLabelRepository;
import com.dps.teknokent.repository.ProgramMentorRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.repository.ProgressUpdateRepository;
import com.dps.teknokent.service.AdminReportContent.Actions;
import com.dps.teknokent.service.AdminReportContent.Attendance;
import com.dps.teknokent.service.AdminReportContent.Comment;
import com.dps.teknokent.service.AdminReportContent.Count;
import com.dps.teknokent.service.AdminReportContent.HomeworkRow;
import com.dps.teknokent.service.AdminReportContent.MeetingRow;
import com.dps.teknokent.service.AdminReportContent.MentorRow;
import com.dps.teknokent.service.AdminReportContent.ProgramPart;
import com.dps.teknokent.service.AdminReportContent.Ratings;
import com.dps.teknokent.service.AdminReportContent.RequestRow;
import com.dps.teknokent.service.AdminReportContent.TeamRow;
import com.dps.teknokent.util.MeetingSlotTimes;

import lombok.RequiredArgsConstructor;

/**
 * Gathers an official report's numbers for some programs over a period of days (inclusive, in the app's zone). The
 * caller checks the admin. Every rule is the one the screens already use: which meetings belong to a program
 * ({@link ProgramReportService#meetingsIn}), what counts as held ({@link CoordinatorMeetingService#statusOf}), and a
 * homework copy's state ({@link ProgramAssignmentService#stateOf}).
 */
@Service
@RequiredArgsConstructor
class AdminReportBuilder {

	static final int MENTEE_QUESTIONS = 4;
	static final int MENTOR_QUESTIONS = 2;
	private static final int SCALE = 5;
	private static final int HIGH_RATING = 4;
	private static final int TOP = 5;
	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final ProgramReportService programReportService;
	private final ProgramAttendanceService programAttendanceService;
	private final ProgramStartupRepository programStartupRepository;
	private final OrganizationRepository organizationRepository;
	private final MentorshipRequestRepository mentorshipRequestRepository;
	private final MeetingFeedbackRepository meetingFeedbackRepository;
	private final ActionItemRepository actionItemRepository;
	private final ProgressUpdateRepository progressUpdateRepository;
	private final ProgramAssignmentRepository programAssignmentRepository;
	private final ProgramMentorRepository programMentorRepository;
	private final ProgramMentorLabelRepository programMentorLabelRepository;
	private final ProgramMentorLabelAssignmentRepository programMentorLabelAssignmentRepository;

	/** What the admin asked for; {@code note} is already trimmed, null when blank. */
	record Request(List<Program> programs, LocalDate from, LocalDate to, @Nullable String note, boolean scores,
			boolean comments) {
	}

	AdminReportContent build(UUID actorId, Request request, Instant now) {
		LocalDate today = LocalDate.ofInstant(now, MeetingSlotTimes.APP_ZONE);
		Instant since = request.from().atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant until = request.to().plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();

		List<UUID> programIds = request.programs().stream().map(Program::getId).toList();
		List<MentorshipRequest> requestsInPeriod = mentorshipRequestRepository
				.findByProgramIdInAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAsc(programIds, since,
						until)
				.stream().filter(AdminReportBuilder::isStartupsOwn).toList();
		Map<UUID, List<MentorshipRequest>> requestsByProgram = requestsInPeriod.stream()
				.collect(Collectors.groupingBy(item -> item.getProgram().getId()));
		Map<UUID, Set<UUID>> mentorsByProgram = programMentorRepository.findByProgramIdIn(programIds).stream()
				.filter(membership -> membership.getStatus() == ProgramMentorStatus.ACCEPTED)
				.collect(Collectors.groupingBy(ProgramMentor::getProgramId,
						Collectors.mapping(ProgramMentor::getMentorId, Collectors.toSet())));

		Map<UUID, List<Organization>> teamsByProgram = new HashMap<>();
		request.programs().forEach(program -> teamsByProgram.put(program.getId(), teamsOf(program)));
		Set<UUID> allTeamIds = teamsByProgram.values().stream().flatMap(List::stream).map(Organization::getId)
				.collect(Collectors.toSet());
		List<ActionItem> actionItems = actionItems(allTeamIds, since, until);

		List<TeamRow> teamRows = new ArrayList<>();
		List<RequestRow> requestRows = new ArrayList<>();
		List<MeetingRow> meetingRows = new ArrayList<>();
		List<HomeworkRow> homeworkRows = new ArrayList<>();
		Map<UUID, Meeting> held = new LinkedHashMap<>();
		List<AdminReportTopics.HeldMeeting> heldInPrograms = new ArrayList<>();
		List<PartDraft> drafts = new ArrayList<>();

		for (Program program : request.programs()) {
			List<Organization> teams = teamsByProgram.getOrDefault(program.getId(), List.of());
			Set<UUID> teamIds = teams.stream().map(Organization::getId).collect(Collectors.toSet());
			List<Meeting> everMeeting = programReportService.meetingsIn(program).stream()
					.filter(meeting -> meeting.getScheduledAt() != null)
					.sorted(Comparator.comparing(Meeting::getScheduledAt))
					.toList();
			Map<String, List<Instant>> heldTimes = heldTimes(everMeeting, now);

			List<MentorshipRequest> requests = requestsByProgram.getOrDefault(program.getId(), List.of());
			for (MentorshipRequest item : requests) {
				requestRows.add(new RequestRow(item.getOrganization().getId(), program.getName(),
						item.getOrganization().getName(),
						item.getMentor().getFullName(), item.getSupportArea().trim(), item.getStatus(),
						LocalDate.ofInstant(item.getCreatedAt(), MeetingSlotTimes.APP_ZONE),
						item.getExpectedOutcome() != null && !item.getExpectedOutcome().isBlank(),
						daysBetween(item.getCreatedAt(), item.getAcceptedAt()),
						daysBetween(item.getCreatedAt(), firstAfter(item.getCreatedAt(), heldTimes.get(
								pairKey(item.getMentor().getId(), item.getOrganization().getId()))))));
			}

			List<Meeting> heldHere = new ArrayList<>();
			List<Meeting> meetings = everMeeting.stream()
					.filter(meeting -> !meeting.getScheduledAt().isBefore(since)
							&& meeting.getScheduledAt().isBefore(until))
					.toList();
			for (Meeting meeting : meetings) {
				MeetingListStatus status = CoordinatorMeetingService.statusOf(meeting, now);
				meetingRows.add(new MeetingRow(meeting.getId(), meeting.getOrganization().getId(),
						meeting.getMentor() == null ? null : meeting.getMentor().getId(), program.getName(),
						LocalDateTime.ofInstant(meeting.getScheduledAt(), MeetingSlotTimes.APP_ZONE),
						meeting.getOrganization().getName(),
						meeting.getMentor() == null ? null : meeting.getMentor().getFullName(),
						expertiseOf(meeting.getMentor()), minutesOf(meeting), status,
						isStartupsOwn(meeting.getMentorshipRequest())
								? meeting.getMentorshipRequest().getMeetingMode()
								: null,
						meeting.getCancelCategory()));
				if (status == MeetingListStatus.HELD) {
					held.put(meeting.getId(), meeting);
					heldInPrograms.add(new AdminReportTopics.HeldMeeting(meeting, program.getId()));
					heldHere.add(meeting);
				}
			}
			for (Organization team : teams) {
				List<Meeting> own = heldHere.stream()
						.filter(meeting -> meeting.getOrganization().getId().equals(team.getId()))
						.toList();
				teamRows.add(new TeamRow(team.getId(), program.getName(), team.getName(),
						team.getFounder() == null ? null : team.getFounder().getFullName(),
						team.getMaturity() == null ? null : team.getMaturity().value(),
						team.getSector() == null ? null : team.getSector().value(),
						team.getFundingStage() == null ? null : team.getFundingStage().value(),
						(int) requests.stream()
								.filter(item -> item.getOrganization().getId().equals(team.getId())).count(),
						own.size(), own.stream().mapToInt(AdminReportBuilder::minutesOf).sum()));
			}
			Set<UUID> mentorPool = mentorsByProgram.getOrDefault(program.getId(), Set.of());
			int activeMentors = (int) heldHere.stream().map(Meeting::getMentor).filter(Objects::nonNull)
					.map(AppUser::getId).distinct().filter(mentorPool::contains).count();

			homeworkRows.addAll(homework(program, teamIds, request.from(), request.to(), today));
			drafts.add(new PartDraft(program, teams, requests.size(), meetings.size(),
					heldHere.stream().map(Meeting::getId).collect(Collectors.toSet()), mentorPool.size(), activeMentors,
					attendance(actorId, program, request.from(), request.to()),
					actions(actionItems.stream()
							.filter(item -> teamIds.contains(item.getOrganization().getId())).toList(), today),
					progressUpdates(teamIds, request.from(), request.to())));
		}

		List<MeetingFeedback> feedback = held.isEmpty()
				? List.of()
				: meetingFeedbackRepository.findByMeetingIdIn(held.keySet());
		Map<UUID, List<Integer>> menteeRatings = menteeRatings(feedback);
		Map<String, String> pairAreas = pairAreas(held.values());
		Map<UUID, Map<UUID, List<String>>> labels = labels(programIds);
		List<ProgramPart> parts = drafts.stream()
				.map(draft -> draft.toPart((int) feedback.stream()
						.filter(item -> draft.held().contains(item.getMeeting().getId()))
						.count()))
				.toList();

		return new AdminReportContent(
				request.from(),
				request.to(),
				today,
				request.note(),
				request.scores(),
				request.comments(),
				parts,
				teamRows,
				requestRows,
				AdminReportTopics.byArea(requestsInPeriod, heldInPrograms,
						meeting -> isStartupsOwn(meeting.getMentorshipRequest())
								? meeting.getMentorshipRequest().getSupportArea()
								: meeting.getMentor() == null ? null
										: pairAreas.get(pairKey(meeting.getMentor().getId(),
												meeting.getOrganization().getId())),
						menteeRatings, request.scores()),
				AdminReportTopics.byLabel(requestsInPeriod, heldInPrograms,
						(programId, mentorId) -> labels.getOrDefault(programId, Map.of()).getOrDefault(mentorId,
								List.of()),
						menteeRatings, request.scores()),
				meetingRows,
				mentors(held.values(), feedback, request.scores()),
				ratings(feedback, held.size()),
				request.comments() ? comments(feedback) : List.of(),
				homeworkRows,
				actions(actionItems, today),
				progressUpdates(allTeamIds, request.from(), request.to()));
	}

	/** A program's numbers before its feedback is counted across all the programs' meetings. */
	private record PartDraft(Program program, List<Organization> teams, int requests, int meetings, Set<UUID> held,
			int mentors, int activeMentors,
			Attendance attendance, Actions actions, long progressUpdates) {

		ProgramPart toPart(int feedback) {
			List<Integer> stages = new ArrayList<>();
			for (StartupMaturity maturity : StartupMaturity.values()) {
				stages.add((int) teams.stream().filter(team -> team.getMaturity() == maturity).count());
			}
			stages.add((int) teams.stream().filter(team -> team.getMaturity() == null).count());
			return new ProgramPart(program.getName(), program.getStartDate(), program.getEndDate(), teams.size(),
					requests, meetings, held.size(), feedback, mentors, activeMentors, stages, attendance, actions,
					progressUpdates);
		}
	}

	/** The program's startups today, as the coordinator's screens count them: approved, and not a personal team. */
	private List<Organization> teamsOf(Program program) {
		List<UUID> ids = programStartupRepository.findByProgramIdOrderByCreatedAtAsc(program.getId()).stream()
				.map(ProgramStartup::getOrganizationId)
				.toList();
		if (ids.isEmpty()) {
			return List.of();
		}
		return organizationRepository.findAllById(ids).stream()
				.filter(team -> !team.isPersonal() && team.isApprovedForProgram())
				.sorted(Comparator.comparing(Organization::getName, TURKISH))
				.toList();
	}

	/** When each mentor and team met, oldest first. */
	private static Map<String, List<Instant>> heldTimes(List<Meeting> meetings, Instant now) {
		Map<String, List<Instant>> times = new HashMap<>();
		for (Meeting meeting : meetings) {
			if (meeting.getMentor() != null
					&& CoordinatorMeetingService.statusOf(meeting, now) == MeetingListStatus.HELD) {
				times.computeIfAbsent(pairKey(meeting.getMentor().getId(), meeting.getOrganization().getId()),
						key -> new ArrayList<>()).add(meeting.getScheduledAt());
			}
		}
		return times;
	}

	private static @Nullable Instant firstAfter(Instant start, @Nullable List<Instant> times) {
		return times == null ? null : times.stream().filter(time -> !time.isBefore(start)).findFirst().orElse(null);
	}

	private static @Nullable Double daysBetween(Instant start, @Nullable Instant end) {
		return end == null ? null : round(Duration.between(start, end).toMinutes() / (24 * 60.0));
	}

	private static int minutesOf(Meeting meeting) {
		return meeting.getDurationMinutes() == null ? 0 : meeting.getDurationMinutes();
	}

	private static String expertiseOf(@Nullable AppUser mentor) {
		return mentor == null ? "" : String.join(", ", mentor.getExpertise());
	}

	private Attendance attendance(UUID actorId, Program program, LocalDate from, LocalDate to) {
		if (!program.isAttendanceEnabled()) {
			return new Attendance(false, 0, 0, null);
		}
		ProgramAttendanceReportResponse report = programAttendanceService.report(actorId, program.getId(), from, to);
		List<Integer> rates = report.sessions().stream()
				.map(ProgramAttendanceReportResponse.Session::rate)
				.filter(Objects::nonNull)
				.toList();
		int participants = (int) report.participants().stream()
				.filter(ProgramAttendanceReportResponse.Participant::current)
				.count();
		Integer average = rates.isEmpty()
				? null
				: (int) Math.round(rates.stream().mapToInt(Integer::intValue).average().orElse(0));
		return new Attendance(true, report.sessions().size(), participants, average);
	}

	private long progressUpdates(Set<UUID> teamIds, LocalDate from, LocalDate to) {
		return teamIds.isEmpty() ? 0
				: progressUpdateRepository.countByOrganizationIdInAndRecordedAtBetween(teamIds, from, to);
	}

	private List<ActionItem> actionItems(Set<UUID> teamIds, Instant since, Instant until) {
		if (teamIds.isEmpty()) {
			return List.of();
		}
		return actionItemRepository
				.findByOrganizationIdInAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(teamIds, since, until)
				.stream()
				// Homework copies are counted in the homework section.
				.filter(item -> item.getProgramAssignment() == null && !item.isProcessAssignment())
				.filter(item -> item.getStatus() != ActionItemStatus.CANCELLED)
				.toList();
	}

	private static Actions actions(List<ActionItem> items, LocalDate today) {
		int completed = (int) items.stream().filter(item -> item.getStatus() == ActionItemStatus.COMPLETED).count();
		List<ActionItem> open = items.stream()
				.filter(item -> item.getStatus() == ActionItemStatus.OPEN
						|| item.getStatus() == ActionItemStatus.IN_PROGRESS)
				.toList();
		int overdue = (int) open.stream()
				.filter(item -> item.getDueDate() != null && item.getDueDate().isBefore(today))
				.count();
		return new Actions(items.size(), completed, open.size(), overdue);
	}

	/** Homework due in the period (or, without a due date, given in it), over the teams in the program today. */
	private List<HomeworkRow> homework(Program program, Set<UUID> teamIds, LocalDate from, LocalDate to,
			LocalDate today) {
		List<ProgramAssignment> assignments = programAssignmentRepository
				.findByProgramIdOrderByCreatedAtDesc(program.getId()).stream()
				.filter(assignment -> {
					LocalDate day = assignment.getDueDate() != null
							? assignment.getDueDate()
							: LocalDate.ofInstant(assignment.getCreatedAt(), MeetingSlotTimes.APP_ZONE);
					return !day.isBefore(from) && !day.isAfter(to);
				})
				.sorted(Comparator.comparing(ProgramAssignment::getDueDate,
						Comparator.nullsLast(Comparator.naturalOrder())))
				.toList();
		if (assignments.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<ActionItem>> copies = actionItemRepository
				.findByProgramAssignmentIdIn(assignments.stream().map(ProgramAssignment::getId).toList()).stream()
				.filter(item -> teamIds.contains(item.getOrganization().getId()))
				.collect(Collectors.groupingBy(item -> item.getProgramAssignment().getId()));
		List<HomeworkRow> rows = new ArrayList<>();
		for (ProgramAssignment assignment : assignments) {
			Map<ProgramAssignmentSubmissionState, Integer> states = new HashMap<>();
			List<Integer> grades = new ArrayList<>();
			List<ActionItem> items = copies.getOrDefault(assignment.getId(), List.of());
			for (ActionItem item : items) {
				states.merge(ProgramAssignmentService.stateOf(item, assignment, today), 1, Integer::sum);
				if (item.getGradeScore() != null) {
					grades.add(item.getGradeScore());
				}
			}
			rows.add(new HomeworkRow(program.getName(), assignment.getTitle(), assignment.getDueDate(), items.size(),
					states.getOrDefault(ProgramAssignmentSubmissionState.SUBMITTED, 0),
					states.getOrDefault(ProgramAssignmentSubmissionState.LATE, 0),
					states.getOrDefault(ProgramAssignmentSubmissionState.OVERDUE, 0),
					states.getOrDefault(ProgramAssignmentSubmissionState.OPEN, 0),
					grades.isEmpty() ? null
							: round(grades.stream().mapToInt(Integer::intValue).average().orElse(0))));
		}
		return rows;
	}

	/**
	 * Whether a startup asked for this itself, in a program. The request a calendar meeting makes has the agenda
	 * somebody
	 * typed as its support area, and nobody chose its mode: that is no topic, and the report leaves such texts out. New
	 * ones have no program; V82 gave the ones before it theirs.
	 */
	private static boolean isStartupsOwn(@Nullable MentorshipRequest request) {
		return request != null && request.getProgram() != null && !request.isMadeForCalendarMeeting();
	}

	/**
	 * The support area of each mentor and team's latest accepted request, for their meetings that have no request of
	 * their own.
	 */
	private Map<String, String> pairAreas(Iterable<Meeting> held) {
		Set<UUID> teams = new HashSet<>();
		for (Meeting meeting : held) {
			if (!isStartupsOwn(meeting.getMentorshipRequest()) && meeting.getMentor() != null) {
				teams.add(meeting.getOrganization().getId());
			}
		}
		Map<String, String> areas = new HashMap<>();
		if (teams.isEmpty()) {
			return areas;
		}
		mentorshipRequestRepository.findByOrganizationIdInAndStatus(teams, MentorshipRequestStatus.ACCEPTED).stream()
				.filter(AdminReportBuilder::isStartupsOwn)
				.sorted(Comparator.comparing(MentorshipRequest::getCreatedAt,
						Comparator.nullsLast(Comparator.reverseOrder())))
				.forEach(item -> areas.putIfAbsent(pairKey(item.getMentor().getId(), item.getOrganization().getId()),
						item.getSupportArea()));
		return areas;
	}

	private static String pairKey(UUID mentorId, UUID organizationId) {
		return mentorId + ":" + organizationId;
	}

	/** Per program, per mentor: the names of the labels coordinators gave that mentor there. */
	private Map<UUID, Map<UUID, List<String>>> labels(List<UUID> programIds) {
		Map<UUID, String> names = new HashMap<>();
		programMentorLabelRepository.findByProgramIdInOrderByNameAsc(programIds)
				.forEach(label -> names.put(label.getId(), label.getName()));
		Map<UUID, Map<UUID, List<String>>> labels = new HashMap<>();
		if (names.isEmpty()) {
			return labels;
		}
		for (UUID programId : programIds) {
			for (ProgramMentorLabelAssignment assignment : programMentorLabelAssignmentRepository
					.findByProgramId(programId)) {
				String name = names.get(assignment.getLabelId());
				if (name != null) {
					labels.computeIfAbsent(programId, id -> new HashMap<>())
							.computeIfAbsent(assignment.getMentorId(), id -> new ArrayList<>()).add(name);
				}
			}
		}
		return labels;
	}

	/** The teams' ratings per meeting, the mentor's own left out. */
	private static Map<UUID, List<Integer>> menteeRatings(List<MeetingFeedback> feedback) {
		Map<UUID, List<Integer>> ratings = new HashMap<>();
		for (MeetingFeedback item : feedback) {
			if (sideOf(item) == MeetingFeedbackSide.MENTEE) {
				item.getRatings().stream()
						.filter(rating -> rating != null && rating >= 1 && rating <= SCALE)
						.forEach(rating -> ratings.computeIfAbsent(item.getMeeting().getId(), id -> new ArrayList<>())
								.add(rating));
			}
		}
		return ratings;
	}

	private static List<Count> top(Map<String, Integer> counts, int limit) {
		return counts.entrySet().stream()
				.sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
						.thenComparing(Map.Entry.comparingByKey(TURKISH)))
				.limit(limit)
				.map(entry -> new Count(entry.getKey(), entry.getValue()))
				.toList();
	}

	static MeetingFeedbackSide sideOf(MeetingFeedback item) {
		AppUser mentor = item.getMeeting().getMentor();
		return mentor != null && mentor.getId().equals(item.getAuthor().getId())
				? MeetingFeedbackSide.MENTOR
				: MeetingFeedbackSide.MENTEE;
	}

	/** Per mentor: held meetings (a group session once, at its longest length), minutes, teams and ratings. */
	private static List<MentorRow> mentors(Iterable<Meeting> held, List<MeetingFeedback> feedback, boolean scores) {
		Map<UUID, List<Meeting>> byMentor = new LinkedHashMap<>();
		for (Meeting meeting : held) {
			if (meeting.getMentor() != null) {
				byMentor.computeIfAbsent(meeting.getMentor().getId(), id -> new ArrayList<>()).add(meeting);
			}
		}
		Map<UUID, List<Integer>> ratingsByMentor = new HashMap<>();
		for (MeetingFeedback item : feedback) {
			AppUser mentor = item.getMeeting().getMentor();
			if (mentor != null && sideOf(item) == MeetingFeedbackSide.MENTEE) {
				item.getRatings().stream()
						.filter(rating -> rating != null && rating >= 1 && rating <= SCALE)
						.forEach(rating -> ratingsByMentor.computeIfAbsent(mentor.getId(), id -> new ArrayList<>())
								.add(rating));
			}
		}
		List<MentorRow> rows = new ArrayList<>();
		byMentor.forEach((mentorId, meetings) -> {
			Map<Instant, Integer> slots = new HashMap<>();
			meetings.forEach(meeting -> slots.merge(meeting.getScheduledAt(), minutesOf(meeting), Math::max));
			int teams = (int) meetings.stream().map(meeting -> meeting.getOrganization().getId()).distinct().count();
			List<Integer> ratings = scores ? ratingsByMentor.getOrDefault(mentorId, List.of()) : List.of();
			AppUser mentor = meetings.get(0).getMentor();
			rows.add(new MentorRow(mentor.getFullName(), expertiseOf(mentor), slots.size(),
					slots.values().stream().mapToInt(Integer::intValue).sum(), teams,
					ratings.isEmpty() ? null : round(ratings.stream().mapToInt(Integer::intValue).average().orElse(0)),
					ratings.size()));
		});
		rows.sort(Comparator.comparingInt(MentorRow::meetings).reversed()
				.thenComparing(MentorRow::name, TURKISH));
		return rows;
	}

	private static Ratings ratings(List<MeetingFeedback> feedback, int heldMeetings) {
		int[] spread = new int[SCALE];
		int[] menteeSums = new int[MENTEE_QUESTIONS];
		int[] menteeCounts = new int[MENTEE_QUESTIONS];
		int[] mentorSums = new int[MENTOR_QUESTIONS];
		int[] mentorCounts = new int[MENTOR_QUESTIONS];
		int menteeForms = 0;
		int mentorForms = 0;
		int menteeHigh = 0;
		Map<String, Integer> qualities = new HashMap<>();
		for (MeetingFeedback item : feedback) {
			MeetingFeedbackSide side = sideOf(item);
			boolean mentee = side == MeetingFeedbackSide.MENTEE;
			if (mentee) {
				menteeForms++;
			} else {
				mentorForms++;
			}
			int[] sums = mentee ? menteeSums : mentorSums;
			int[] counts = mentee ? menteeCounts : mentorCounts;
			List<Integer> ratings = item.getRatings();
			for (int question = 0; question < Math.min(ratings.size(), sums.length); question++) {
				Integer rating = ratings.get(question);
				if (rating == null || rating < 1 || rating > SCALE) {
					continue;
				}
				sums[question] += rating;
				counts[question]++;
				if (mentee) {
					spread[rating - 1]++;
					menteeHigh += rating >= HIGH_RATING ? 1 : 0;
				}
			}
			MeetingFeedbackAnswers.split(item.getBenefits(), side).qualities()
					.forEach(quality -> qualities.merge(quality, 1, Integer::sum));
		}
		int menteeTotal = 0;
		int menteeAnswers = 0;
		for (int question = 0; question < MENTEE_QUESTIONS; question++) {
			menteeTotal += menteeSums[question];
			menteeAnswers += menteeCounts[question];
		}
		return new Ratings(menteeForms, mentorForms, averages(menteeSums, menteeCounts),
				averages(mentorSums, mentorCounts),
				menteeAnswers == 0 ? null : round((double) menteeTotal / menteeAnswers), menteeAnswers, menteeHigh,
				Arrays.stream(spread).boxed().toList(), heldMeetings,
				(int) feedback.stream().map(item -> item.getMeeting().getId()).distinct().count(),
				top(qualities, TOP));
	}

	private static List<@Nullable Double> averages(int[] sums, int[] counts) {
		List<@Nullable Double> averages = new ArrayList<>();
		for (int question = 0; question < sums.length; question++) {
			averages.add(counts[question] == 0 ? null : round((double) sums[question] / counts[question]));
		}
		return averages;
	}

	/** The free-text notes by month, then by their text, so their order does not follow the meetings'. */
	private static List<Comment> comments(List<MeetingFeedback> feedback) {
		List<Comment> comments = new ArrayList<>();
		for (MeetingFeedback item : feedback) {
			MeetingFeedbackSide side = sideOf(item);
			String note = MeetingFeedbackAnswers.split(item.getBenefits(), side).note();
			if (note != null) {
				comments.add(new Comment(side,
						YearMonth.from(item.getCreatedAt().atZone(MeetingSlotTimes.APP_ZONE)), note));
			}
		}
		comments.sort(Comparator.comparing(Comment::month).thenComparing(Comment::text, TURKISH));
		return comments;
	}

	private static double round(double value) {
		return Math.round(value * 10) / 10.0;
	}
}
