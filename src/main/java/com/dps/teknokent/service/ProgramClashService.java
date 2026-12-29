package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramEventKind;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.domain.WeekVisibility;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramClashNotice;
import com.dps.teknokent.entity.ProgramEvent;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.entity.ProgramWeek;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.ProgramClashNoticeRepository;
import com.dps.teknokent.repository.ProgramCoordinatorRepository;
import com.dps.teknokent.repository.ProgramEventRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.ProgramStartupRepository;
import com.dps.teknokent.repository.ProgramWeekRepository;
import com.dps.teknokent.util.MeetingSlotTimes;
import com.dps.teknokent.util.ProgramCoordination;
import com.dps.teknokent.util.SessionClashes;
import com.dps.teknokent.util.SessionClashes.Clash;
import com.dps.teknokent.util.SessionClashes.Session;
import com.dps.teknokent.util.Texts;

import lombok.extern.slf4j.Slf4j;

/**
 * Tells people when a startup in two running programs has sessions of both at the same time: the coordinators of both
 * programs in the app and by e-mail, the team in the app. The programs are compared on a schedule rather than where a
 * plan, an event, the program's dates or its teams change, so every way a clash can appear is covered.
 *
 * <p>
 * Weekly sessions, special days and events count, an entry without a time for its whole day; deadlines do not. The
 * clashes found together for one team and two programs go in one message, continued in another when they do not fit,
 * and
 * each is sent once (see {@link ProgramClashNotice}). The team is not told of a clash in a week its coordinator hides
 * until the week is shown.
 */
@Slf4j
@Service
public class ProgramClashService {

	/** Longer than any plan (at most 104 weeks), so every session still ahead is compared. */
	private static final Duration AHEAD = Duration.ofDays(800);
	/** shortcut: an event that began longer ago is not compared, raise it if events ever run longer. */
	private static final Duration BEHIND = Duration.ofDays(31);
	private static final String TEAM_HREF = "/calendar";
	private static final String COORDINATOR_HREF = "/coordinator/calendar";
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy")
			.withZone(MeetingSlotTimes.APP_ZONE);
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);
	private static final DateTimeFormatter DAY_AND_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);

	private final ProgramRepository programRepository;
	private final ProgramStartupRepository programStartupRepository;
	private final ProgramWeekRepository programWeekRepository;
	private final ProgramEventRepository programEventRepository;
	private final ProgramCoordinatorRepository programCoordinatorRepository;
	private final ProgramClashNoticeRepository noticeRepository;
	private final OrganizationRepository organizationRepository;
	private final AppUserRepository appUserRepository;
	private final ProgramPlanCalendarService planCalendar;
	private final NotificationService notificationService;
	private final TransactionTemplate reading;
	private final TransactionTemplate writing;
	private final Clock clock;

	@Autowired
	public ProgramClashService(ProgramRepository programRepository, ProgramStartupRepository programStartupRepository,
			ProgramWeekRepository programWeekRepository, ProgramEventRepository programEventRepository,
			ProgramCoordinatorRepository programCoordinatorRepository, ProgramClashNoticeRepository noticeRepository,
			OrganizationRepository organizationRepository, AppUserRepository appUserRepository,
			ProgramPlanCalendarService planCalendar, NotificationService notificationService,
			PlatformTransactionManager transactionManager) {
		this(programRepository, programStartupRepository, programWeekRepository, programEventRepository,
				programCoordinatorRepository, noticeRepository, organizationRepository, appUserRepository, planCalendar,
				notificationService, transactionManager, Clock.systemUTC());
	}

	ProgramClashService(ProgramRepository programRepository, ProgramStartupRepository programStartupRepository,
			ProgramWeekRepository programWeekRepository, ProgramEventRepository programEventRepository,
			ProgramCoordinatorRepository programCoordinatorRepository, ProgramClashNoticeRepository noticeRepository,
			OrganizationRepository organizationRepository, AppUserRepository appUserRepository,
			ProgramPlanCalendarService planCalendar, NotificationService notificationService,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.programRepository = programRepository;
		this.programStartupRepository = programStartupRepository;
		this.programWeekRepository = programWeekRepository;
		this.programEventRepository = programEventRepository;
		this.programCoordinatorRepository = programCoordinatorRepository;
		this.noticeRepository = noticeRepository;
		this.organizationRepository = organizationRepository;
		this.appUserRepository = appUserRepository;
		this.planCalendar = planCalendar;
		this.notificationService = notificationService;
		this.reading = new TransactionTemplate(transactionManager);
		this.reading.setReadOnly(true);
		this.writing = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/** A team's clashes between two of its programs; the program with the smaller id comes first, always. */
	private record TeamClashes(UUID organizationId, Program first, Program second, List<Clash> clashes) {
	}

	/**
	 * One message per team and pair of programs, each in its own transaction, so one that fails is retried next time.
	 */
	public void notifyNewClashes() {
		Instant now = clock.instant();
		List<TeamClashes> found = reading.execute(status -> findClashes(now));
		if (found == null) {
			return;
		}
		for (TeamClashes team : found) {
			try {
				writing.executeWithoutResult(status -> notifyNew(team, now));
			} catch (RuntimeException failure) {
				log.warn("Clash notice failed for team {} in programs {} and {}", team.organizationId(),
						team.first().getId(), team.second().getId(), failure);
			}
		}
	}

	private List<TeamClashes> findClashes(Instant now) {
		Map<UUID, Program> running = programRepository.findByStatus(ProgramStatus.ACTIVE).stream()
				.collect(Collectors.toMap(Program::getId, Function.identity()));
		Map<UUID, List<Program>> programsByTeam = new LinkedHashMap<>();
		for (ProgramStartup row : programStartupRepository.findByProgramIdInOrderByCreatedAtAsc(running.keySet())) {
			Program program = running.get(row.getProgramId());
			if (program != null) {
				programsByTeam.computeIfAbsent(row.getOrganizationId(), id -> new ArrayList<>()).add(program);
			}
		}
		programsByTeam.values().removeIf(programs -> programs.size() < 2);
		if (programsByTeam.isEmpty()) {
			return List.of();
		}
		Map<UUID, Program> compared = new HashMap<>();
		programsByTeam.values().forEach(programs -> programs.forEach(item -> compared.put(item.getId(), item)));
		Map<UUID, List<Session>> sessions = upcomingSessions(compared, now);

		List<TeamClashes> found = new ArrayList<>();
		programsByTeam.forEach((organizationId, joined) -> {
			List<Program> programs = joined.stream().sorted(Comparator.comparing(Program::getId)).toList();
			for (int i = 0; i < programs.size(); i++) {
				for (int j = i + 1; j < programs.size(); j++) {
					Program first = programs.get(i);
					Program second = programs.get(j);
					List<Clash> clashes = SessionClashes.between(
							sessions.getOrDefault(first.getId(), List.of()),
							sessions.getOrDefault(second.getId(), List.of()));
					if (!clashes.isEmpty()) {
						found.add(new TeamClashes(organizationId, first, second, clashes));
					}
				}
			}
		});
		return found;
	}

	private Map<UUID, List<Session>> upcomingSessions(Map<UUID, Program> programs, Instant now) {
		Instant from = now.minus(BEHIND);
		Instant until = now.plus(AHEAD);
		Set<String> hiddenWeeks = programWeekRepository.findByProgramIdIn(programs.keySet()).stream()
				.filter(week -> week.getMenteeVisibility() == WeekVisibility.HIDDEN)
				.map(ProgramClashService::weekKey)
				.collect(Collectors.toSet());
		List<ProgramEvent> events = programEventRepository
				.findByProgramIdInAndStartsAtBetweenOrderByStartsAtAsc(programs.keySet(), from, until).stream()
				.filter(event -> event.getKind() == ProgramEventKind.EVENT)
				.toList();
		Map<UUID, List<Session>> sessions = new HashMap<>();
		events.forEach(event -> sessions.computeIfAbsent(event.getProgramId(), id -> new ArrayList<>())
				.add(Session.of(event.getTitle(), event.getStartsAt(), event.getEndsAt(), false, false)));
		planCalendar.forCoordinator(programs.values(), from, until, events)
				.forEach(entry -> sessions.computeIfAbsent(entry.programId(), id -> new ArrayList<>())
						.add(Session.of(entry.title(), entry.startsAt(), entry.endsAt(), entry.plan().allDay(),
								hiddenWeeks.contains(weekKey(entry.programId(), entry.plan().week())))));
		sessions.values().forEach(items -> items.removeIf(session -> !session.endsAt().isAfter(now)));
		return sessions;
	}

	private void notifyNew(TeamClashes found, Instant now) {
		Organization team = organizationRepository.findById(found.organizationId())
				.filter(Organization::isApprovedForProgram)
				.orElse(null);
		if (team == null) {
			return;
		}
		Map<List<Object>, ProgramClashNotice> sent = new HashMap<>();
		noticeRepository.findByOrganizationIdAndFirstProgramIdAndSecondProgramId(team.getId(), found.first().getId(),
				found.second().getId()).forEach(notice -> sent.put(timesOf(notice), notice));
		// Two sessions of one program at the same time are one clash; the one the team may see speaks for both.
		Map<List<Object>, Clash> clashes = new LinkedHashMap<>();
		found.clashes().forEach(clash -> clashes.merge(timesOf(clash), clash,
				(kept, other) -> kept.hidden() ? other : kept));

		List<Clash> forCoordinators = new ArrayList<>();
		List<Clash> forTeam = new ArrayList<>();
		clashes.forEach((times, clash) -> {
			ProgramClashNotice notice = sent.get(times);
			if (notice == null) {
				notice = notice(found, clash, now);
				forCoordinators.add(clash);
			}
			if (!notice.isTeamNotified() && !clash.hidden()) {
				notice.setTeamNotified(true);
				forTeam.add(clash);
			}
			noticeRepository.save(notice);
		});
		if (forCoordinators.isEmpty() && forTeam.isEmpty()) {
			return;
		}
		List<AppUser> coordinators = ProgramCoordination.runners(List.of(found.first(), found.second()),
				programCoordinatorRepository, appUserRepository).values().stream()
				.flatMap(List::stream)
				.toList();
		Set<UUID> told = new HashSet<>();
		if (!forCoordinators.isEmpty()) {
			coordinators.stream()
					.filter(coordinator -> told.add(coordinator.getId()))
					.forEach(coordinator -> {
						List<String> bodies = bodies(coordinator, team, found, forCoordinators);
						// One mail with the whole list, however many notifications it takes.
						notificationService.createAndMail(coordinator, NotificationCategory.GENERAL, title(coordinator),
								bodies.getFirst(), COORDINATOR_HREF,
								body(coordinator, team, lines(coordinator, found, forCoordinators)));
						bodies.stream().skip(1).forEach(body -> notificationService.create(coordinator,
								title(coordinator), body, COORDINATOR_HREF));
					});
		}
		if (!forTeam.isEmpty()) {
			appUserRepository.findByOrganizationIdOrderByFullNameAsc(team.getId()).stream()
					.filter(member -> member.has(UserRole.MENTEE)
							&& member.getStatus() == UserAccountStatus.APPROVED && told.add(member.getId()))
					.forEach(member -> bodies(member, team, found, forTeam).forEach(
							body -> notificationService.create(member, title(member), body, TEAM_HREF)));
		}
	}

	private static String title(AppUser reader) {
		return Texts.get(reader, "notification.programClash.title");
	}

	/** The whole list in as few texts as fit in a notification, which would otherwise cut the end off. */
	private static List<String> bodies(AppUser reader, Organization team, TeamClashes found, List<Clash> clashes) {
		List<String> bodies = new ArrayList<>();
		List<String> fitting = new ArrayList<>();
		for (String line : lines(reader, found, clashes)) {
			fitting.add(line);
			if (fitting.size() > 1 && body(reader, team, fitting).length() > NotificationService.BODY_MAX) {
				fitting.removeLast();
				bodies.add(body(reader, team, fitting));
				fitting = new ArrayList<>(List.of(line));
			}
		}
		bodies.add(body(reader, team, fitting));
		return bodies;
	}

	private static String body(AppUser reader, Organization team, List<String> lines) {
		return Texts.get(reader, "notification.programClash.body", team.getName(), String.join("\n", lines));
	}

	private static List<String> lines(AppUser reader, TeamClashes found, List<Clash> clashes) {
		return clashes.stream()
				.map(clash -> Texts.get(reader, "notification.programClash.line", DAY.format(clash.startsAt()),
						found.first().getName(), clash.first().title(), timeOf(reader, clash.first()),
						found.second().getName(), clash.second().title(), timeOf(reader, clash.second())))
				.toList();
	}

	/** "18:00–20:00", "18:00", "tüm gün"; with its days for an event that runs over several. */
	private static String timeOf(AppUser reader, Session session) {
		if (session.allDay()) {
			return Texts.get(reader, "notification.programClash.allDay");
		}
		if (session.startOnly()) {
			return TIME.format(session.startsAt());
		}
		if (dayOf(session.startsAt()).equals(dayOf(session.endsAt()))) {
			return TIME.format(session.startsAt()) + "–" + TIME.format(session.endsAt());
		}
		return DAY_AND_TIME.format(session.startsAt()) + " – " + DAY_AND_TIME.format(session.endsAt());
	}

	private static LocalDate dayOf(Instant instant) {
		return LocalDate.ofInstant(instant, MeetingSlotTimes.APP_ZONE);
	}

	private static ProgramClashNotice notice(TeamClashes found, Clash clash, Instant now) {
		ProgramClashNotice notice = new ProgramClashNotice();
		notice.setId(UUID.randomUUID());
		notice.setOrganizationId(found.organizationId());
		notice.setFirstProgramId(found.first().getId());
		notice.setFirstStartsAt(clash.first().startsAt());
		notice.setFirstEndsAt(clash.first().endsAt());
		notice.setSecondProgramId(found.second().getId());
		notice.setSecondStartsAt(clash.second().startsAt());
		notice.setSecondEndsAt(clash.second().endsAt());
		notice.setCreatedAt(now);
		return notice;
	}

	private static List<Object> timesOf(Clash clash) {
		return List.of(clash.first().startsAt(), clash.first().endsAt(), clash.second().startsAt(),
				clash.second().endsAt());
	}

	private static List<Object> timesOf(ProgramClashNotice notice) {
		return List.of(notice.getFirstStartsAt(), notice.getFirstEndsAt(), notice.getSecondStartsAt(),
				notice.getSecondEndsAt());
	}

	private static String weekKey(ProgramWeek week) {
		return weekKey(week.getProgramId(), week.getWeekNumber());
	}

	private static String weekKey(UUID programId, @Nullable Integer week) {
		return programId + ":" + week;
	}
}
