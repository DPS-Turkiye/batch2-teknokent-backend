package com.dps.teknokent.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.MentorTask;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.Mentorship;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.repository.MeetingTodoRepository;
import com.dps.teknokent.service.CoordinatorProgramService.Snapshot;
import com.dps.teknokent.util.ProgramActivity;

import lombok.RequiredArgsConstructor;

/**
 * The tasks mentors set their teams, which coordinators follow as counts: the ones assigned on a request or meeting,
 * and those on the meetings' Yapılacaklar lists that the mentor typed or the meeting's report suggested. Ödevler,
 * cancelled tasks and what the team wrote for itself are left out.
 */
@Service
@RequiredArgsConstructor
public class MentorTaskService {

	private final ActionItemRepository actionItemRepository;
	private final MeetingTodoRepository meetingTodoRepository;

	/** Per program, the tasks set in it, also after their mentorship ended or their team left. */
	@Transactional(readOnly = true)
	public Map<UUID, List<MentorTask>> byProgram(List<Program> programs, Snapshot snapshot) {
		Set<UUID> organizationIds = new HashSet<>();
		programs.forEach(program -> organizationIds.addAll(CoordinatorProgramService.activityTeams(snapshot, program)));
		List<UUID> programIds = programs.stream().map(Program::getId).toList();
		Stream<MentorTask> assigned = actionItemRepository.findTasksOfTeamsOrPrograms(organizationIds, programIds)
				.stream()
				.filter(MentorTaskService::fromItsMentor)
				.map(item -> new MentorTask(
						item.mentor().getId(),
						item.getOrganization().getId(),
						ProgramActivity.programOf(item, mentorshipsOf(item.getOrganization().getId(), snapshot)),
						item.getStatus() == ActionItemStatus.COMPLETED,
						item.getDueDate()));
		Stream<MentorTask> onMeetings = meetingTodoRepository
				.findMentorTodosOfTeamsOrPrograms(organizationIds, programIds)
				.stream()
				.map(todo -> new MentorTask(
						todo.getMeeting().getMentor().getId(),
						todo.getMeeting().getOrganization().getId(),
						ProgramActivity.programOf(todo.getMeeting(),
								mentorshipsOf(todo.getMeeting().getOrganization().getId(), snapshot)),
						todo.getDone(),
						null));
		List<MentorTask> tasks = Stream.concat(assigned, onMeetings).toList();
		Map<UUID, List<MentorTask>> byProgram = new HashMap<>();
		for (Program program : programs) {
			Set<UUID> teams = snapshot.startups().getOrDefault(program.getId(), List.of()).stream()
					.map(ProgramStartup::getOrganizationId)
					.collect(Collectors.toSet());
			// Nothing says where it was set: it counts with the programs its team is in today, as a meeting does.
			byProgram.put(program.getId(), tasks.stream()
					.filter(task -> task.programId() == null
							? teams.contains(task.organizationId())
							: task.programId().equals(program.getId()))
					.toList());
		}
		return byProgram;
	}

	/** Older tasks do not say who added them; they count, as only the mentor's screen adds any. */
	private static boolean fromItsMentor(ActionItem item) {
		return item.mentor() != null
				&& (item.getCreatedBy() == null || item.getCreatedBy().getId().equals(item.mentor().getId()));
	}

	private static Collection<Mentorship> mentorshipsOf(UUID organizationId, Snapshot snapshot) {
		return snapshot.mentorships().getOrDefault(organizationId, List.of());
	}
}
