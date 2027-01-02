package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.MentorTask;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingTodo;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.repository.ActionItemRepository;
import com.dps.teknokent.repository.MeetingTodoRepository;
import com.dps.teknokent.service.CoordinatorProgramService.Snapshot;

@ExtendWith(MockitoExtension.class)
class MentorTaskServiceTest {

	@Mock
	private ActionItemRepository actionItemRepository;
	@Mock
	private MeetingTodoRepository meetingTodoRepository;
	@InjectMocks
	private MentorTaskService service;

	private static final LocalDate DUE = LocalDate.of(2026, 12, 20);

	private final Program here = program();
	private final Program there = program();
	private final AppUser ayse = user();
	private final Organization lumen = organization();
	private final Organization left = organization();

	@Test
	void bothListsCountInTheProgramTheyWereSetInAlsoForATeamThatLeft() {
		ActionItem done = item(request(ayse, lumen, here), ActionItemStatus.COMPLETED);
		done.setDueDate(DUE);
		ActionItem ofATeamThatLeft = item(request(ayse, left, here), ActionItemStatus.IN_PROGRESS);
		ActionItem elsewhere = item(request(ayse, lumen, there), ActionItemStatus.OPEN);
		ActionItem ofNoMentor = item(null, ActionItemStatus.OPEN);
		ofNoMentor.setOrganization(lumen);
		ActionItem addedByTheTeam = item(request(ayse, lumen, here), ActionItemStatus.COMPLETED);
		addedByTheTeam.setCreatedBy(user());
		done.setCreatedBy(ayse);
		when(actionItemRepository.findTasksOfTeamsOrPrograms(Set.of(lumen.getId()), List.of(here.getId())))
				.thenReturn(List.of(done, ofATeamThatLeft, elsewhere, ofNoMentor, addedByTheTeam));
		when(meetingTodoRepository.findMentorTodosOfTeamsOrPrograms(Set.of(lumen.getId()), List.of(here.getId())))
				.thenReturn(List.of(todo(request(ayse, lumen, here), true)));

		assertThat(service.byProgram(List.of(here), snapshot()).get(here.getId())).containsExactlyInAnyOrder(
				new MentorTask(ayse.getId(), lumen.getId(), here.getId(), true, DUE),
				new MentorTask(ayse.getId(), left.getId(), here.getId(), false, null),
				new MentorTask(ayse.getId(), lumen.getId(), here.getId(), true, null));
	}

	@Test
	void aTaskThatNamesNoProgramCountsOnlyWhereItsTeamIsToday() {
		when(actionItemRepository.findTasksOfTeamsOrPrograms(any(), any()))
				.thenReturn(List.of(item(request(ayse, lumen, null), ActionItemStatus.OPEN),
						item(request(ayse, left, null), ActionItemStatus.OPEN)));
		when(meetingTodoRepository.findMentorTodosOfTeamsOrPrograms(any(), any())).thenReturn(List.of());

		var byProgram = service.byProgram(List.of(here, there), snapshot());

		assertThat(byProgram.get(here.getId())).extracting(MentorTask::organizationId).containsExactly(lumen.getId());
		assertThat(byProgram.get(there.getId())).isEmpty();
	}

	/** Lumen is in the first program; the other team was in it and left. */
	private Snapshot snapshot() {
		ProgramStartup startup = new ProgramStartup();
		startup.setProgramId(here.getId());
		startup.setOrganizationId(lumen.getId());
		return new Snapshot(DUE, Instant.EPOCH, Map.of(), Map.of(), Map.of(here.getId(), List.of(startup)), Map.of(),
				Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Set.of());
	}

	private static ActionItem item(MentorshipRequest request, ActionItemStatus status) {
		ActionItem item = new ActionItem();
		item.setMentorshipRequest(request);
		item.setOrganization(request == null ? null : request.getOrganization());
		item.setStatus(status);
		return item;
	}

	private static MeetingTodo todo(MentorshipRequest request, boolean done) {
		Meeting meeting = new Meeting();
		meeting.setMentorshipRequest(request);
		meeting.setMentor(request.getMentor());
		meeting.setOrganization(request.getOrganization());
		MeetingTodo todo = MeetingTodo.fromReport(meeting, "Rakip analizi", 0);
		todo.setDone(done);
		return todo;
	}

	private static MentorshipRequest request(AppUser mentor, Organization organization, Program program) {
		MentorshipRequest request = new MentorshipRequest();
		request.setMentor(mentor);
		request.setOrganization(organization);
		request.setProgram(program);
		return request;
	}

	private static Program program() {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		return program;
	}

	private static AppUser user() {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		return user;
	}

	private static Organization organization() {
		Organization organization = new Organization();
		organization.setId(UUID.randomUUID());
		return organization;
	}
}
