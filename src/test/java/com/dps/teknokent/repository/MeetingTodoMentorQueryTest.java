package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MeetingTodo;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.Program;

import jakarta.persistence.EntityManager;

@DataJpaTest
class MeetingTodoMentorQueryTest {

	private static final Instant START = Instant.parse("2026-12-01T10:00:00Z");
	private static final Instant LATER = Instant.parse("2026-12-02T10:00:00Z");

	@Autowired
	private MeetingTodoRepository meetingTodoRepository;
	@Autowired
	private ActionItemRepository actionItemRepository;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private EntityManager entityManager;

	private Organization lumen;
	private AppUser mentor;
	private AppUser mentee;

	@BeforeEach
	void setUp() {
		lumen = organization("Lumen");
		mentor = user("todo-mentor@tekno.com", UserRole.MENTOR);
		mentee = user("todo-mentee@tekno.com", UserRole.MENTEE);
	}

	@Test
	void theMentorsAndTheReportsTodosAreFoundButNotTheTeamsOwn() {
		Meeting meeting = meeting(lumen, mentor, START);
		entityManager.persist(MeetingTodo.of(meeting, "Mentordan", mentor, 0));
		entityManager.persist(MeetingTodo.of(meeting, "Takımdan", mentee, 1));
		entityManager.persist(MeetingTodo.fromReport(meeting, "Rapordan", 2));
		entityManager.persist(MeetingTodo.fromReport(meeting(lumen, null, START.plusSeconds(60)), "Mentorsuz", 0));
		entityManager.persist(MeetingTodo.fromReport(meeting(organization("Atlas"), mentor, START.plusSeconds(120)),
				"Başka takım", 0));

		assertThat(found()).containsExactlyInAnyOrder("Mentordan", "Rapordan");
	}

	@Test
	void aReportHiddenForLackOfConsentHidesItsTodosInEveryCopyOfTheSessionButNotTheMentorsOwn() {
		Meeting withdrawn = meeting(lumen, mentor, START);
		entityManager.persist(MeetingTodo.fromReport(withdrawn, "Geri çekildi", 0));
		entityManager.persist(MeetingTodo.of(withdrawn, "Mentordan", mentor, 1));
		Meeting blocked = meeting(organization("Atlas"), mentor, START.plusSeconds(3600));
		// The same mentor's session with Lumen at that start is a copy of the blocked one.
		entityManager.persist(MeetingTodo.fromReport(meeting(lumen, mentor, START.plusSeconds(3600)), "Kopya", 0));
		entityManager.persist(MeetingTodo.fromReport(meeting(lumen, mentor, START.plusSeconds(7200)), "Rapordan", 0));
		meetingRepository.markRecordingWithdrawn(List.of(withdrawn.getId()), LATER);
		meetingRepository.markRecordingBlocked(List.of(blocked.getId()), LATER);

		assertThat(found()).containsExactlyInAnyOrder("Mentordan", "Rapordan");
	}

	@Test
	void aSessionCopyIsAlsoRecognisedByItsRoomAlone() {
		AppUser otherMentor = user("todo-other-mentor@tekno.com", UserRole.MENTOR);
		Meeting blocked = meeting(organization("Atlas"), otherMentor, START);
		blocked.setMeetLink("https://meet.google.com/abc-defg-hij");
		Meeting sameRoom = meeting(lumen, mentor, START);
		sameRoom.setMeetLink("https://meet.google.com/abc-defg-hij");
		entityManager.persist(MeetingTodo.fromReport(sameRoom, "Kopya", 0));
		assertThat(found()).containsExactly("Kopya");

		meetingRepository.markRecordingBlocked(List.of(blocked.getId()), LATER);

		assertThat(found()).isEmpty();
	}

	@Test
	void aTeamThatLeftIsFoundThroughTheProgramItsRequestWasMadeIn() {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName("METU Stars 2026");
		program.setCreatedBy(mentor.getId());
		program.setCreatedAt(Instant.parse("2026-09-01T10:00:00Z"));
		entityManager.persist(program);
		MentorshipRequest request = request(program);
		Meeting meeting = meeting(lumen, mentor, START);
		meeting.setMentorshipRequest(request);
		entityManager.persist(MeetingTodo.fromReport(meeting, "Rapordan", 0));
		ActionItem item = new ActionItem();
		item.setOrganization(lumen);
		item.setMeeting(meeting);
		item.setOwner(mentee);
		item.setTitle("Görüşmeden");
		item.setStatus(ActionItemStatus.OPEN);
		entityManager.persist(item);
		entityManager.flush();
		entityManager.clear();

		assertThat(meetingTodoRepository.findMentorTodosOfTeamsOrPrograms(List.of(), List.of(program.getId())))
				.extracting(MeetingTodo::getTitle).containsExactly("Rapordan");
		assertThat(actionItemRepository.findTasksOfTeamsOrPrograms(List.of(), List.of(program.getId())))
				.extracting(ActionItem::getTitle).containsExactly("Görüşmeden");
		assertThat(meetingTodoRepository.findMentorTodosOfTeamsOrPrograms(List.of(), List.of(UUID.randomUUID())))
				.isEmpty();
	}

	private MentorshipRequest request(Program program) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(mentee);
		request.setOrganization(lumen);
		request.setMentor(mentor);
		request.setProgram(program);
		request.setRequestedForName("Mentee");
		request.setSupportArea("Finans");
		request.setSummary("Finans");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(MeetingMode.ONLINE);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		entityManager.persist(request);
		return request;
	}

	private List<String> found() {
		entityManager.flush();
		entityManager.clear();
		return meetingTodoRepository
				.findMentorTodosOfTeamsOrPrograms(List.of(lumen.getId()), List.of(UUID.randomUUID()))
				.stream()
				.map(MeetingTodo::getTitle)
				.toList();
	}

	private Meeting meeting(Organization organization, AppUser with, Instant at) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(organization);
		meeting.setMentor(with);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(30);
		meeting.setStatus(MeetingStatus.COMPLETED);
		entityManager.persist(meeting);
		return meeting;
	}

	private Organization organization(String name) {
		Organization organization = new Organization();
		organization.setName(name);
		entityManager.persist(organization);
		return organization;
	}

	private AppUser user(String email, UserRole role) {
		AppUser user = new AppUser();
		user.setEmail(email);
		user.setFullName(email);
		user.setRole(role);
		entityManager.persist(user);
		return user;
	}
}
