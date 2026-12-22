package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingCadence;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.responses.CoordinatorMeetingDetailResponse;
import com.dps.teknokent.dto.responses.CoordinatorMeetingListResponse;
import com.dps.teknokent.dto.responses.PageResponse;
import com.dps.teknokent.dto.responses.ProgramMeetingFeedbackResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingFeedbackRepository;
import com.dps.teknokent.service.CoordinatorProgramService.Snapshot;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.MeetingsExport;
import com.dps.teknokent.util.TextUtils;

import lombok.RequiredArgsConstructor;

/**
 * The meetings list of coordinators and admins: every mentoring meeting of the teams in the caller's programs, past
 * and planned, cancelled ones included, with one status each. A coordinator sees their own programs, an admin every
 * program; a meeting outside them does not exist for the caller.
 */
@Service
@RequiredArgsConstructor
public class CoordinatorMeetingService {

	static final int DEFAULT_RANGE_DAYS = 30;
	static final int MAX_RANGE_DAYS = 366;
	static final int MAX_PAGE_SIZE = 100;
	static final int MIN_YEAR = 2000;
	static final int MAX_YEAR = 2100;

	// Meetings of several teams often share a slot; the id keeps their order, and so the pages, the same per call.
	private static final Comparator<Placed> NEWEST_FIRST = Comparator
			.comparing((Placed placed) -> placed.meeting().getScheduledAt(), Comparator.reverseOrder())
			.thenComparing(placed -> placed.meeting().getId());

	private static final Collator TURKISH = Collator.getInstance(Locale.forLanguageTag("tr"));

	private final CoordinatorProgramService programService;
	private final MeetingFeedbackRepository meetingFeedbackRepository;

	/**
	 * {@code from} and {@code to} are inclusive days in the app's time zone, the last and next
	 * {@value #DEFAULT_RANGE_DAYS} days when both are left out, and a range of the same length from the one given
	 * otherwise; {@code programId}, {@code mentorId} and {@code status} narrow the list when given.
	 */
	@Transactional(readOnly = true)
	public CoordinatorMeetingListResponse list(
			UUID actorId,
			@Nullable LocalDate from,
			@Nullable LocalDate to,
			@Nullable UUID programId,
			@Nullable UUID mentorId,
			@Nullable MeetingListStatus status,
			int page,
			int size) {
		if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
			throw new InvalidRequestException("A page is a number from 0, with 1 to " + MAX_PAGE_SIZE + " rows.");
		}
		Found found = find(actorId, from, to, programId, mentorId, status);
		List<Placed> pageRows = found.matching().stream().skip((long) page * size).limit(size).toList();
		Map<String, MentorshipRequest> pairRequests = latestAcceptedRequests(pageRows, found.snapshot());
		List<CoordinatorMeetingListResponse.Row> rows = pageRows.stream()
				.map(placed -> row(placed, found.snapshot(), pairRequests))
				.toList();
		return new CoordinatorMeetingListResponse(
				found.from(),
				found.to(),
				PageResponse.of(rows, page, size, found.matching().size()),
				found.programs(),
				found.mentors(),
				found.statusCounts());
	}

	/**
	 * Every meeting {@link #list} would page through for the same filters. A topic that is an agenda somebody typed
	 * for a calendar meeting is left out, since a file travels further than the screen.
	 */
	@Transactional(readOnly = true)
	public MeetingsExport.Content export(
			UUID actorId,
			@Nullable LocalDate from,
			@Nullable LocalDate to,
			@Nullable UUID programId,
			@Nullable UUID mentorId,
			@Nullable MeetingListStatus status) {
		Found found = find(actorId, from, to, programId, mentorId, status);
		Map<String, MentorshipRequest> pairRequests = latestAcceptedRequests(found.matching(), found.snapshot());
		return new MeetingsExport.Content(found.from(), found.to(), found.matching().stream()
				.map(placed -> {
					AppUser mentor = placed.meeting().getMentor();
					MentorshipRequest topicSource = topicSource(placed.meeting(), pairRequests);
					return new MeetingsExport.Line(
							row(placed, found.snapshot(), pairRequests),
							mentor == null ? List.of() : List.copyOf(mentor.getExpertise()),
							topicSource != null && topicSource.isMadeForCalendarMeeting());
				})
				.toList());
	}

	/** The meetings the filters match, newest first, and what the filters can offer. */
	private record Found(
			Snapshot snapshot,
			LocalDate from,
			LocalDate to,
			List<Placed> matching,
			List<CoordinatorMeetingListResponse.Option> programs,
			List<CoordinatorMeetingListResponse.Option> mentors,
			List<CoordinatorMeetingListResponse.StatusCount> statusCounts) {
	}

	private Found find(
			UUID actorId,
			@Nullable LocalDate from,
			@Nullable LocalDate to,
			@Nullable UUID programId,
			@Nullable UUID mentorId,
			@Nullable MeetingListStatus status) {
		List<Program> managed = programService.managedPrograms(programService.requireCoordinatorOrAdmin(actorId));
		List<Program> scope = programId != null
				? List.of(programService.requireManagedProgram(actorId, programId))
				: managed;
		Snapshot snapshot = programService.snapshot(scope);
		LocalDate start = from != null ? from
				: to != null ? to.minusDays(2L * DEFAULT_RANGE_DAYS) : snapshot.today().minusDays(DEFAULT_RANGE_DAYS);
		LocalDate end = to != null ? to
				: from != null ? from.plusDays(2L * DEFAULT_RANGE_DAYS) : snapshot.today().plusDays(DEFAULT_RANGE_DAYS);
		if (start.getYear() < MIN_YEAR || end.getYear() > MAX_YEAR) {
			throw new InvalidRequestException(
					"The meetings list covers the years " + MIN_YEAR + " to " + MAX_YEAR + ".");
		}
		if (end.isBefore(start)) {
			throw new InvalidRequestException("The range cannot end before it starts.");
		}
		if (ChronoUnit.DAYS.between(start, end) >= MAX_RANGE_DAYS) {
			throw new InvalidRequestException("The meetings list covers at most " + MAX_RANGE_DAYS + " days.");
		}
		Instant rangeStart = start.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();
		Instant rangeEnd = end.plusDays(1).atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant();

		List<Placed> inRange = placements(scope, snapshot).values().stream()
				.filter(placed -> {
					Instant at = placed.meeting().getScheduledAt();
					return !at.isBefore(rangeStart) && at.isBefore(rangeEnd);
				})
				.sorted(NEWEST_FIRST)
				.toList();

		Map<UUID, String> mentorNames = new HashMap<>();
		inRange.stream()
				.map(placed -> placed.meeting().getMentor())
				.filter(Objects::nonNull)
				.forEach(mentor -> mentorNames.putIfAbsent(mentor.getId(), mentor.getFullName()));
		List<Placed> ofMentor = mentorId == null
				? inRange
				: inRange.stream().filter(placed -> isMentor(placed.meeting(), mentorId)).toList();
		Map<MeetingListStatus, Integer> counts = new EnumMap<>(MeetingListStatus.class);
		ofMentor.forEach(placed -> counts.merge(statusOf(placed.meeting(), snapshot.now()), 1, Integer::sum));
		List<Placed> matching = status == null
				? ofMentor
				: ofMentor.stream().filter(placed -> statusOf(placed.meeting(), snapshot.now()) == status).toList();

		return new Found(
				snapshot,
				start,
				end,
				matching,
				managed.stream()
						.map(program -> new CoordinatorMeetingListResponse.Option(program.getId(), program.getName()))
						.toList(),
				mentorNames.entrySet().stream()
						.map(entry -> new CoordinatorMeetingListResponse.Option(entry.getKey(), entry.getValue()))
						.sorted(Comparator.comparing(CoordinatorMeetingListResponse.Option::name, TURKISH))
						.toList(),
				counts.entrySet().stream()
						.map(entry -> new CoordinatorMeetingListResponse.StatusCount(entry.getKey(), entry.getValue()))
						.toList());
	}

	/** One meeting of the caller's programs; 404 for any other, so its existence is not given away. */
	@Transactional(readOnly = true)
	public CoordinatorMeetingDetailResponse detail(UUID actorId, UUID meetingId) {
		List<Program> scope = programService.managedPrograms(programService.requireCoordinatorOrAdmin(actorId));
		Snapshot snapshot = programService.snapshot(scope);
		Placed placed = placements(scope, snapshot).get(meetingId);
		if (placed == null) {
			throw new ResourceNotFoundException("Meeting not found: " + meetingId);
		}
		Meeting meeting = placed.meeting();
		MentorshipRequest request = meeting.getMentorshipRequest();
		List<CoordinatorMeetingDetailResponse.Rating> ratings = meetingFeedbackRepository
				.findByMeetingIdOrderByCreatedAtAsc(meetingId).stream()
				.map(ProgramMeetingFeedbackResponse::from)
				.map(feedback -> new CoordinatorMeetingDetailResponse.Rating(feedback.side(), feedback.ratings(),
						feedback.submittedAt()))
				.toList();
		return new CoordinatorMeetingDetailResponse(
				row(placed, snapshot, latestAcceptedRequests(List.of(placed), snapshot)),
				request == null ? null : TextUtils.normalizeOptional(request.getExpectedOutcome()),
				request == null || request.getRequester() == null ? null : request.getRequester().getFullName(),
				meeting.getHeldConfirmedAt(),
				meeting.getNoShowAt(),
				meeting.getCancelledAt(),
				ratings);
	}

	/**
	 * The one status the list shows. A no-show is the mentor's mark on a meeting that was due; a meeting is held
	 * when completed or confirmed by its mentor; one that ended without either stays unconfirmed rather than guessed.
	 */
	static MeetingListStatus statusOf(Meeting meeting, Instant now) {
		if (meeting.getNoShowAt() != null) {
			return MeetingListStatus.NO_SHOW;
		}
		if (meeting.getStatus() == MeetingStatus.CANCELLED) {
			return MeetingListStatus.CANCELLED;
		}
		if (meeting.getStatus() == MeetingStatus.COMPLETED || meeting.getHeldConfirmedAt() != null) {
			return MeetingListStatus.HELD;
		}
		Instant end = meeting.getScheduledAt().plus(meeting.getDurationMinutes(), ChronoUnit.MINUTES);
		return end.isAfter(now) ? MeetingListStatus.PLANNED : MeetingListStatus.UNCONFIRMED;
	}

	/** A meeting with a request has that request's format; one without is regular when the pair has a mentorship. */
	static @Nullable MeetingCadence cadenceOf(Meeting meeting, Snapshot snapshot) {
		MentorshipRequest request = meeting.getMentorshipRequest();
		if (request != null) {
			return switch (request.getMentorshipFormat()) {
			case SINGLE_MEETING -> MeetingCadence.SINGLE;
			case SHORT_TERM, REGULAR -> MeetingCadence.REGULAR;
			case EXPERT_REFERRAL -> null;
			};
		}
		AppUser mentor = meeting.getMentor();
		if (mentor == null) {
			return null;
		}
		boolean mentored = snapshot.mentorships().getOrDefault(meeting.getOrganization().getId(), List.of()).stream()
				.anyMatch(mentorship -> mentorship.getMentor() != null
						&& mentorship.getMentor().getId().equals(mentor.getId()));
		return mentored ? MeetingCadence.REGULAR : null;
	}

	private record Placed(Meeting meeting, Program program) {
	}

	/**
	 * Every meeting that counts in these programs, under the first program it counts in, as Takvim places it: a
	 * team's meetings stay with the program they were held in after the team moves on.
	 */
	private static Map<UUID, Placed> placements(List<Program> programs, Snapshot snapshot) {
		Map<UUID, Placed> placed = new LinkedHashMap<>();
		for (Program program : programs) {
			for (UUID organizationId : CoordinatorProgramService.activityTeams(snapshot, program)) {
				for (Meeting meeting : snapshot.meetingsByOrganization().getOrDefault(organizationId, List.of())) {
					if (meeting.getScheduledAt() != null && !placed.containsKey(meeting.getId())
							&& CoordinatorProgramService.countsIn(meeting, program, snapshot)) {
						placed.put(meeting.getId(), new Placed(meeting, program));
					}
				}
			}
		}
		return placed;
	}

	private static CoordinatorMeetingListResponse.Row row(
			Placed placed,
			Snapshot snapshot,
			Map<String, MentorshipRequest> pairRequests) {
		Meeting meeting = placed.meeting();
		AppUser mentor = meeting.getMentor();
		AppUser cancelledBy = meeting.getCancelledBy();
		MentorshipRequest own = meeting.getMentorshipRequest();
		MentorshipRequest topicSource = topicSource(meeting, pairRequests);
		return new CoordinatorMeetingListResponse.Row(
				meeting.getId(),
				meeting.getScheduledAt(),
				meeting.getDurationMinutes(),
				placed.program().getId(),
				placed.program().getName(),
				mentor == null ? null : mentor.getId(),
				mentor == null ? null : mentor.getFullName(),
				meeting.getOrganization().getId(),
				meeting.getOrganization().getName(),
				topicSource == null ? null : TextUtils.normalizeOptional(topicSource.getSupportArea()),
				own == null ? null : own.getMeetingMode(),
				cadenceOf(meeting, snapshot),
				statusOf(meeting, snapshot.now()),
				meeting.getCancelCategory(),
				cancelledBy == null ? null : cancelledBy.getFullName(),
				meeting.isCancelledLate());
	}

	private static @Nullable MentorshipRequest topicSource(
			Meeting meeting,
			Map<String, MentorshipRequest> pairRequests) {
		MentorshipRequest own = meeting.getMentorshipRequest();
		AppUser mentor = meeting.getMentor();
		return own != null || mentor == null
				? own
				: pairRequests.get(CoordinatorProgramService.pairKey(mentor.getId(),
						meeting.getOrganization().getId()));
	}

	/**
	 * A meeting booked without a request takes its topic from the pair's latest accepted request, as the
	 * Mentörlükler screen does.
	 */
	private static Map<String, MentorshipRequest> latestAcceptedRequests(List<Placed> rows, Snapshot snapshot) {
		Map<String, MentorshipRequest> latest = new HashMap<>();
		rows.stream()
				.filter(placed -> placed.meeting().getMentorshipRequest() == null
						&& placed.meeting().getMentor() != null)
				.map(placed -> placed.meeting().getOrganization().getId())
				.distinct()
				.flatMap(organizationId -> snapshot.acceptedRequests().getOrDefault(organizationId, List.of()).stream())
				.filter(request -> request.getMentor() != null)
				.sorted(Comparator.comparing(MentorshipRequest::getCreatedAt,
						Comparator.nullsLast(Comparator.reverseOrder())))
				.forEach(request -> latest.putIfAbsent(
						CoordinatorProgramService.pairKey(request.getMentor().getId(),
								request.getOrganization().getId()),
						request));
		return latest;
	}

	private static boolean isMentor(Meeting meeting, UUID mentorId) {
		return meeting.getMentor() != null && meeting.getMentor().getId().equals(mentorId);
	}
}
