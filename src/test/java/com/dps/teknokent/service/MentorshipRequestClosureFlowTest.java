package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.NotificationCategory;
import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CancelMeetingRequest;
import com.dps.teknokent.dto.requests.CreateMeetingBatchRequest;
import com.dps.teknokent.dto.requests.MeetingRecipient;
import com.dps.teknokent.dto.responses.MeetingResponse;
import com.dps.teknokent.dto.responses.ProgramTeamDetailResponse.ClosableRequest;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.MentorshipRequestMessage;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;
import com.dps.teknokent.entity.ProgramStartup;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.NotificationRepository;

import jakarta.persistence.EntityManager;

/**
 * Closing a request that was made by mistake, with the real services and database: by staff from the team's panel, and
 * by itself when the calendar session that made it is cancelled.
 */
@SpringBootTest
@Transactional
class MentorshipRequestClosureFlowTest {

	private static final String REASON = "Yanlış takıma açıldı";

	private final Instant nextWeek = Instant.now().plus(Duration.ofDays(7)).truncatedTo(ChronoUnit.MINUTES);

	@Autowired
	private MentorshipRequestClosureService closure;
	@Autowired
	private MeetingService meetings;
	@Autowired
	private NotificationRepository notifications;
	@Autowired
	private EntityManager entityManager;
	@MockitoBean
	private ActivityMailService mails;

	private AppUser admin;
	private AppUser coordinator;
	private AppUser otherCoordinator;
	private AppUser mentor;
	private AppUser founder;
	private AppUser member;
	private AppUser secondFounder;
	private Organization team;
	private Organization secondTeam;
	private Program program;

	@BeforeEach
	void aProgramWithAMentorAndTwoTeams() {
		admin = persistUser("admin", UserRole.ADMIN, null);
		coordinator = persistUser("coordinator", UserRole.COORDINATOR, null);
		otherCoordinator = persistUser("other-coordinator", UserRole.COORDINATOR, null);
		mentor = persistUser("mentor", UserRole.MENTOR, null);
		team = persistTeam("Atlas");
		founder = persistUser("founder", UserRole.MENTEE, team);
		member = persistUser("member", UserRole.MENTEE, team);
		team.setFounder(founder);
		secondTeam = persistTeam("Boreas");
		secondFounder = persistUser("second-founder", UserRole.MENTEE, secondTeam);
		secondTeam.setFounder(secondFounder);
		program = persistProgram("Hızlandırma", coordinator);
		persistProgram("Başka program", otherCoordinator);
		for (Organization organization : List.of(team, secondTeam)) {
			ProgramStartup membership = new ProgramStartup();
			membership.setId(UUID.randomUUID());
			membership.setCreatedAt(Instant.now());
			membership.setProgramId(program.getId());
			membership.setOrganizationId(organization.getId());
			entityManager.persist(membership);
		}
		joinProgram(mentor);
		entityManager.flush();
	}

	@Test
	void aCoordinatorClosesAWaitingRequestAndTheRequesterAndMentorSeeWhy() {
		MentorshipRequest request = persistRequest(MentorshipRequestStatus.PENDING, program);

		closure.closeByStaff(request.getId(), coordinator.getId(), REASON);

		MentorshipRequest closed = reloaded(request.getId());
		assertThat(closed.getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
		assertThat(closed.getRejectionReason()).isEqualTo(REASON);
		for (AppUser reader : List.of(founder, mentor)) {
			assertThat(noticesOf(reader)).singleElement().satisfies(notice -> assertThat(notice.getBody())
					.contains(REASON, coordinator.getFullName()));
			verify(mails).send(argThat(user -> user.getId().equals(reader.getId())), eq(NotificationCategory.GENERAL),
					any(), any(), any(), contains(REASON));
		}
		assertThat(noticesOf(member)).isEmpty();
	}

	@Test
	void closingAnAcceptedRequestCancelsItsPlannedMeetingInTheSameStepAndKeepsWhatPeopleWrote() {
		MentorshipRequest request = persistRequest(MentorshipRequestStatus.ACCEPTED, program);
		Meeting meeting = persistMeeting(request, nextWeek, MeetingStatus.SCHEDULED);
		MentorshipRequestMessage message = persistMessage(request);

		closure.closeByStaff(request.getId(), admin.getId(), REASON);

		assertThat(reloaded(request.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
		Meeting cancelled = entityManager.find(Meeting.class, meeting.getId());
		assertThat(cancelled.getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(entityManager.find(MentorshipRequestMessage.class, message.getId())).isNotNull();
		// One notice for both, not a second one about the meeting.
		assertThat(noticesOf(mentor)).singleElement()
				.satisfies(notice -> assertThat(notice.getBody()).contains("görüşme de iptal edildi"));
	}

	@Test
	void aRequestWhoseMeetingHasStartedOrWasHeldStaysOpen() {
		MentorshipRequest started = persistRequest(MentorshipRequestStatus.ACCEPTED, program);
		persistMeeting(started, Instant.now().minus(Duration.ofMinutes(5)), MeetingStatus.SCHEDULED);

		assertThatThrownBy(() -> closure.closeByStaff(started.getId(), coordinator.getId(), REASON))
				.isInstanceOf(ConflictException.class);

		assertThat(reloaded(started.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(noticesOf(founder)).isEmpty();
	}

	@Test
	void anAcceptedRequestWithAMeetingThatIsNotLinkedToItStaysOpen() {
		MentorshipRequest request = persistRequest(MentorshipRequestStatus.ACCEPTED, program);
		Meeting unlinked = persistMeeting(request, nextWeek, MeetingStatus.SCHEDULED);
		unlinked.setMentorshipRequest(null);
		entityManager.flush();

		assertThatThrownBy(() -> closure.closeByStaff(request.getId(), coordinator.getId(), REASON))
				.isInstanceOf(ConflictException.class);
		assertThat(closableIds()).isEmpty();
	}

	@ParameterizedTest
	@EnumSource(value = MentorshipRequestStatus.class, names = { "DECLINED", "WITHDRAWN" })
	void aClosedRequestIsNotClosedAgain(MentorshipRequestStatus status) {
		MentorshipRequest request = persistRequest(status, program);

		assertThatThrownBy(() -> closure.closeByStaff(request.getId(), admin.getId(), REASON))
				.isInstanceOf(ConflictException.class);
		assertThat(noticesOf(founder)).isEmpty();
	}

	@Test
	void onlyAdminsAndTheProgramsOwnCoordinatorsMayClose() {
		MentorshipRequest inProgram = persistRequest(MentorshipRequestStatus.PENDING, program);
		MentorshipRequest withoutProgram = persistRequest(MentorshipRequestStatus.PENDING, null);

		for (MentorshipRequest request : List.of(inProgram, withoutProgram)) {
			assertThatThrownBy(() -> closure.closeByStaff(request.getId(), otherCoordinator.getId(), REASON))
					.isInstanceOf(ResourceNotFoundException.class);
			for (AppUser outsider : List.of(mentor, founder, member)) {
				assertThatThrownBy(() -> closure.closeByStaff(request.getId(), outsider.getId(), REASON))
						.isInstanceOf(InvalidRequestException.class);
			}
			assertThat(reloaded(request.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.PENDING);
		}

		closure.closeByStaff(withoutProgram.getId(), coordinator.getId(), REASON);
		assertThat(reloaded(withoutProgram.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
	}

	@Test
	void theTeamPanelListsOnlyWhatStaffCanClose() {
		MentorshipRequest waiting = persistRequest(MentorshipRequestStatus.PENDING, program);
		MentorshipRequest planned = persistRequest(MentorshipRequestStatus.ACCEPTED, null);
		persistMeeting(planned, nextWeek, MeetingStatus.SCHEDULED);
		MentorshipRequest held = persistRequest(MentorshipRequestStatus.ACCEPTED, program);
		persistMeeting(held, Instant.now().minus(Duration.ofDays(1)), MeetingStatus.COMPLETED);
		persistRequest(MentorshipRequestStatus.DECLINED, program);
		persistRequest(MentorshipRequestStatus.PENDING, persistProgram("Üçüncü program", otherCoordinator));

		List<ClosableRequest> closable = closure.closableRequests(program.getId(), team.getId());

		assertThat(closable).extracting(ClosableRequest::id)
				.containsExactlyInAnyOrder(waiting.getId(), planned.getId());
		assertThat(closable).filteredOn(item -> item.id().equals(planned.getId())).singleElement()
				.satisfies(item -> assertThat(item.meetingAt()).isEqualTo(nextWeek));
	}

	@Test
	void cancellingACalendarSessionClosesTheRequestsItMadeAndTellsEachTeam() {
		List<MeetingResponse> batch = planBatch();
		List<UUID> requestIds = requestIdsOf(batch);
		assertThat(requestIds).hasSize(2);

		cancel(batch.getFirst().id(), mentor);

		for (UUID requestId : requestIds) {
			MentorshipRequest closed = reloaded(requestId);
			assertThat(closed.getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
			assertThat(closed.getRejectionReason()).contains("Görüşme iptal edildiği için");
		}
		for (AppUser mentee : List.of(founder, member, secondFounder)) {
			assertThat(closingNoticesOf(mentee)).hasSize(1);
			verify(mails).send(argThat(user -> user.getId().equals(mentee.getId())),
					eq(NotificationCategory.MEETING_CHANGE), any(), any(), any(),
					contains("takvimden açılan mentorluk talebi de kapatıldı"));
		}
	}

	@Test
	void anAdminDeletingACalendarSessionClosesItsRequestsAndTellsEachTeam() {
		List<MeetingResponse> batch = planBatch();
		List<UUID> requestIds = requestIdsOf(batch);

		meetings.deleteRoom(batch.getFirst().id(), admin.getId());

		assertThat(requestIds).allSatisfy(id -> assertThat(reloaded(id).getStatus())
				.isEqualTo(MentorshipRequestStatus.DECLINED));
		for (AppUser mentee : List.of(founder, member, secondFounder)) {
			assertThat(closingNoticesOf(mentee)).hasSize(1);
		}
	}

	@Test
	void aTeamCancellingItsOwnMeetingKeepsItsRequest() {
		List<MeetingResponse> batch = planBatch();
		Meeting own = meetingOf(batch, team);
		UUID requestId = own.getMentorshipRequest().getId();

		cancel(own.getId(), founder);

		assertThat(entityManager.find(Meeting.class, own.getId()).getStatus()).isEqualTo(MeetingStatus.CANCELLED);
		assertThat(reloaded(requestId).getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(closingNoticesOf(member)).isEmpty();
	}

	@ParameterizedTest
	@EnumSource
	void aCalendarRequestThatPeopleUsedStaysOpenWhileTheOtherTeamsCloses(Use use) {
		List<MeetingResponse> batch = planBatch();
		Meeting used = meetingOf(batch, team);
		MentorshipRequest request = used.getMentorshipRequest();
		UUID otherRequestId = meetingOf(batch, secondTeam).getMentorshipRequest().getId();
		switch (use) {
		case MESSAGE -> persistMessage(request);
		case TASK -> persistTask(task -> task.setMentorshipRequest(request));
		case TASK_OF_THE_MEETING -> persistTask(task -> task.setMeeting(used));
		case FILE_OF_THE_MEETING -> persistFile(used);
		case PLANNED_SESSIONS -> request.planSessions(4);
		case ANOTHER_MEETING -> persistMeeting(request, nextWeek.plus(Duration.ofDays(7)),
				MeetingStatus.SCHEDULED);
		case HELD_MEETING -> persistMeeting(request, Instant.now().minus(Duration.ofDays(7)),
				MeetingStatus.COMPLETED).setMentorshipRequest(null);
		}
		entityManager.flush();

		cancel(used.getId(), mentor);

		assertThat(reloaded(request.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(closingNoticesOf(member)).isEmpty();
		assertThat(noticesOf(member)).extracting(Notification::getTitle).contains("Görüşme iptal edildi");
		assertThat(reloaded(otherRequestId).getStatus()).isEqualTo(MentorshipRequestStatus.DECLINED);
	}

	@Test
	void aRequestTheTeamSentItselfStaysOpenWhenItsCalendarMeetingIsCancelled() {
		MentorshipRequest own = persistRequest(MentorshipRequestStatus.PENDING, program);
		List<MeetingResponse> batch = planBatch();
		Meeting meeting = meetingOf(batch, team);
		assertThat(meeting.getMentorshipRequest().getId()).isEqualTo(own.getId());

		cancel(meeting.getId(), mentor);

		assertThat(reloaded(own.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		verify(mails, never()).send(argThat(user -> user.getId().equals(founder.getId())), any(), any(), any(), any(),
				contains("takvimden açılan mentorluk talebi"));
	}

	@Test
	void anotherMentorsRequestStaysOpenWhenTheirCopyGoesWithTheSession() {
		AppUser second = persistUser("second-mentor", UserRole.MENTOR, null);
		joinProgram(second);
		MentorshipRequest kept = persistRequest(MentorshipRequestStatus.ACCEPTED, null);
		kept.setMentor(second);
		kept.setMentorMessage(MentorshipRequest.FROM_CALENDAR);
		kept.setSummary(kept.getSupportArea());
		entityManager.flush();
		Meeting own = meetingOf(planBatch(Set.of(second.getId())), team);

		cancel(own.getId(), mentor);

		assertThat(reloaded(own.getMentorshipRequest().getId()).getStatus())
				.isEqualTo(MentorshipRequestStatus.DECLINED);
		assertThat(reloaded(kept.getId()).getStatus()).isEqualTo(MentorshipRequestStatus.ACCEPTED);
		assertThat(noticesOf(second)).extracting(Notification::getTitle).contains("Görüşme iptal edildi");
		assertThat(closingNoticesOf(second)).isEmpty();
	}

	@Test
	void aLongCancelNoteDoesNotPushTheClosedRequestOutOfTheNotice() {
		List<MeetingResponse> batch = planBatch();

		meetings.cancel(batch.getFirst().id(), mentor.getId(),
				new CancelMeetingRequest(MeetingCancelCategory.OTHER, "a".repeat(500)));

		assertThat(closingNoticesOf(member)).hasSize(1);
	}

	@Test
	void theMentorReadsTheNameOfAMenteeOnTheirOwnNotOfTheirHiddenTeam() {
		team.setPersonal(true);
		MentorshipRequest request = persistRequest(MentorshipRequestStatus.PENDING, program);

		closure.closeByStaff(request.getId(), admin.getId(), REASON);

		assertThat(noticesOf(mentor)).singleElement().satisfies(notice -> assertThat(notice.getBody())
				.contains(founder.getFullName()).doesNotContain(team.getName()));
	}

	enum Use {
		MESSAGE, TASK, TASK_OF_THE_MEETING, FILE_OF_THE_MEETING, PLANNED_SESSIONS, ANOTHER_MEETING, HELD_MEETING
	}

	private List<MeetingResponse> planBatch() {
		return planBatch(Set.of());
	}

	private List<MeetingResponse> planBatch(Set<UUID> copyTo) {
		List<MeetingResponse> batch = meetings.createBatch(mentor.getId(), new CreateMeetingBatchRequest(nextWeek, 45,
				"Yatırım sunumu", null, false, List.of(), Stream.of(team, secondTeam)
						.map(organization -> new MeetingRecipient(null, program.getId(), organization.getId()))
						.toList(),
				copyTo));
		entityManager.flush();
		entityManager.clear();
		return batch;
	}

	private void cancel(UUID meetingId, AppUser actor) {
		meetings.cancel(meetingId, actor.getId(),
				new CancelMeetingRequest(MeetingCancelCategory.SCHEDULE_CONFLICT, null));
	}

	private Meeting meetingOf(List<MeetingResponse> batch, Organization organization) {
		return batch.stream().map(response -> entityManager.find(Meeting.class, response.id()))
				.filter(meeting -> meeting.getOrganization().getId().equals(organization.getId()))
				.findFirst().orElseThrow();
	}

	private List<UUID> requestIdsOf(List<MeetingResponse> batch) {
		return batch.stream().map(response -> entityManager.find(Meeting.class, response.id()))
				.map(meeting -> meeting.getMentorshipRequest().getId()).toList();
	}

	private List<UUID> closableIds() {
		return closure.closableRequests(program.getId(), team.getId()).stream().map(ClosableRequest::id).toList();
	}

	private MentorshipRequest reloaded(UUID requestId) {
		entityManager.flush();
		entityManager.clear();
		return entityManager.find(MentorshipRequest.class, requestId);
	}

	private List<Notification> noticesOf(AppUser reader) {
		entityManager.flush();
		return notifications.findByRecipientIdOrderByCreatedAtDesc(reader.getId());
	}

	private List<Notification> closingNoticesOf(AppUser reader) {
		return noticesOf(reader).stream().filter(notice -> notice.getBody().contains("talebi de kapatıldı")).toList();
	}

	private MentorshipRequest persistRequest(MentorshipRequestStatus status, @Nullable Program inProgram) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(founder);
		request.setOrganization(team);
		request.setMentor(mentor);
		request.setProgram(inProgram);
		request.setRequestedForName("Atlas ekibi");
		request.setSupportArea("Satış");
		request.setSummary("Satış ekibini kurmak istiyoruz");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.REGULAR);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(status);
		entityManager.persist(request);
		entityManager.flush();
		return request;
	}

	private Meeting persistMeeting(MentorshipRequest request, Instant at, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(request.getOrganization());
		meeting.setMentor(request.getMentor());
		meeting.setMentorshipRequest(request);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setAgenda("Satış");
		meeting.setStatus(status);
		entityManager.persist(meeting);
		entityManager.flush();
		return meeting;
	}

	private MentorshipRequestMessage persistMessage(MentorshipRequest request) {
		MentorshipRequestMessage message = new MentorshipRequestMessage();
		message.setRequest(request);
		message.setAuthor(member);
		message.setMessageType(MentorshipRequestMessageType.MENTEE_MESSAGE);
		message.setBody("Sunumu ekledik");
		entityManager.persist(message);
		return message;
	}

	private void persistTask(Consumer<ActionItem> link) {
		ActionItem task = new ActionItem();
		task.setOrganization(team);
		task.setOwner(member);
		task.setTitle("Sunumu güncelle");
		task.setStatus(ActionItemStatus.OPEN);
		link.accept(task);
		entityManager.persist(task);
	}

	private void persistFile(Meeting meeting) {
		StoredDocument file = new StoredDocument();
		file.setId(UUID.randomUUID());
		file.setCreatedAt(Instant.now());
		file.setUserId(member.getId());
		file.setOrganizationId(team.getId());
		file.setKind(DocumentKind.MEETING_FILE);
		file.setOriginalFilename("sunum.pdf");
		file.setContentType("application/pdf");
		file.setSizeBytes(10);
		file.setS3Key("closure-test/" + UUID.randomUUID());
		file.setMeetingId(meeting.getId());
		entityManager.persist(file);
	}

	private void joinProgram(AppUser joining) {
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setCreatedAt(Instant.now());
		membership.setProgramId(program.getId());
		membership.setMentorId(joining.getId());
		membership.setStatus(ProgramMentorStatus.ACCEPTED);
		membership.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		entityManager.persist(membership);
	}

	private Program persistProgram(String name, AppUser creator) {
		Program created = new Program();
		created.setId(UUID.randomUUID());
		created.setName(name);
		created.setCreatedBy(creator.getId());
		created.setCreatedAt(Instant.now());
		entityManager.persist(created);
		return created;
	}

	private Organization persistTeam(String name) {
		Organization organization = new Organization();
		organization.setName(name);
		entityManager.persist(organization);
		return organization;
	}

	private AppUser persistUser(String name, UserRole role, @Nullable Organization organization) {
		AppUser user = new AppUser();
		user.setEmail(name + "-closure@example.com");
		user.setFullName(name + " closure");
		user.setRole(role);
		user.setOrganization(organization);
		entityManager.persist(user);
		return user;
	}
}
