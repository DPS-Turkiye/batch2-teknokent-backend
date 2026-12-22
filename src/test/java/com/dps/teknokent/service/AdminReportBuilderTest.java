package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.AttendanceSessionKind;
import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.StartupMaturity;
import com.dps.teknokent.domain.StartupSector;
import com.dps.teknokent.domain.UserAccountStatus;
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
import com.dps.teknokent.entity.ProgramMentorLabel;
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
import com.dps.teknokent.service.AdminReportContent.ProgramPart;
import com.dps.teknokent.service.AdminReportContent.TopicRow;
import com.dps.teknokent.util.MeetingSlotTimes;

@ExtendWith(MockitoExtension.class)
class AdminReportBuilderTest {

	private static final UUID ACTOR = UUID.randomUUID();
	private static final LocalDate FROM = LocalDate.parse("2026-12-01");
	private static final LocalDate TO = LocalDate.parse("2026-12-22");
	private static final Instant NOW = at("2026-12-22T12:00");

	@Mock
	private ProgramReportService programReportService;
	@Mock
	private ProgramAttendanceService programAttendanceService;
	@Mock
	private ProgramStartupRepository programStartupRepository;
	@Mock
	private OrganizationRepository organizationRepository;
	@Mock
	private MentorshipRequestRepository mentorshipRequestRepository;
	@Mock
	private MeetingFeedbackRepository meetingFeedbackRepository;
	@Mock
	private ActionItemRepository actionItemRepository;
	@Mock
	private ProgressUpdateRepository progressUpdateRepository;
	@Mock
	private ProgramAssignmentRepository programAssignmentRepository;
	@Mock
	private ProgramMentorRepository programMentorRepository;
	@Mock
	private ProgramMentorLabelRepository programMentorLabelRepository;
	@Mock
	private ProgramMentorLabelAssignmentRepository programMentorLabelAssignmentRepository;

	@InjectMocks
	private AdminReportBuilder builder;

	private final Program atlas = program("Atlas Girişim Programı", true);
	private final Program kuzey = program("Kuzey Hızlandırma", false);
	private final AppUser deniz = user("Deniz Arslan");
	private final AppUser oguz = user("Oğuz Kılıç");
	private final AppUser leyla = user("Leyla Şimşek");
	private final Organization robotik = team("Atölye Robotik", StartupMaturity.MVP, deniz);
	private final Organization bulut = team("Bulut Yazılım", null, null);
	private final Organization personal = team("Kişisel", null, null);
	private final Organization pending = team("Onay Bekleyen", null, null);

	@Test
	void countsEachProgramByTheRulesTheScreensUse() {
		stubScenario();

		AdminReportContent content = builder.build(ACTOR,
				new AdminReportBuilder.Request(List.of(atlas, kuzey), FROM, TO, "Not", true, true), NOW);

		assertThat(content.createdOn()).isEqualTo(TO);
		ProgramPart first = content.programs().get(0);
		assertThat(first.name()).isEqualTo("Atlas Girişim Programı");
		assertThat(first.teams()).isEqualTo(2);
		assertThat(first.requests()).isEqualTo(2);
		assertThat(first.meetings()).isEqualTo(5);
		assertThat(first.held()).isEqualTo(2);
		assertThat(first.feedback()).isEqualTo(3);
		assertThat(first.stages()).containsExactly(0, 0, 1, 0, 0, 1);
		assertThat(first.attendance()).isEqualTo(new AdminReportContent.Attendance(true, 3, 2, 71));
		assertThat(first.actions()).isEqualTo(new AdminReportContent.Actions(2, 1, 1, 1));
		assertThat(first.progressUpdates()).isEqualTo(3);

		ProgramPart second = content.programs().get(1);
		assertThat(second.teams()).isEqualTo(1);
		assertThat(second.requests()).isZero();
		assertThat(second.meetings()).isEqualTo(1);
		assertThat(second.held()).isEqualTo(1);
		assertThat(second.feedback()).isEqualTo(2);
		assertThat(second.attendance().enabled()).isFalse();
		verify(programAttendanceService, never()).report(any(), eq(kuzey.getId()), any(), any());

		assertThat(content.teams()).extracting(AdminReportContent.TeamRow::program, AdminReportContent.TeamRow::team,
				AdminReportContent.TeamRow::leader, AdminReportContent.TeamRow::maturity,
				AdminReportContent.TeamRow::sector, AdminReportContent.TeamRow::requests,
				AdminReportContent.TeamRow::held, AdminReportContent.TeamRow::minutes)
				.containsExactly(
						tuple("Atlas Girişim Programı", "Atölye Robotik", "Deniz Arslan", "MVP", "Donanım", 1, 1, 60),
						tuple("Atlas Girişim Programı", "Bulut Yazılım", null, null, null, 1, 1, 45),
						tuple("Kuzey Hızlandırma", "Atölye Robotik", "Deniz Arslan", "MVP", "Donanım", 0, 1, 60));
		assertThat(content.requests()).extracting(AdminReportContent.RequestRow::topic,
				AdminReportContent.RequestRow::outcomeWritten, AdminReportContent.RequestRow::acceptDays,
				AdminReportContent.RequestRow::meetingDays)
				.containsExactly(tuple("Finansman", true, 1.5, 2.0), tuple("Pazarlama", false, null, null));
		assertThat(content.meetings()).extracting(AdminReportContent.MeetingRow::mode)
				.containsExactly(null, MeetingMode.ONLINE, null, null, null, MeetingMode.ONLINE);
		assertThat(content.meetings().get(3).cancelReason()).isEqualTo(MeetingCancelCategory.ILLNESS);
		assertThat(first.mentors()).isEqualTo(2);
		assertThat(first.activeMentors()).isEqualTo(1);
		assertThat(second.mentors()).isZero();
		assertThat(content.meetings()).extracting(AdminReportContent.MeetingRow::status)
				.containsExactly(MeetingListStatus.HELD, MeetingListStatus.HELD, MeetingListStatus.UNCONFIRMED,
						MeetingListStatus.CANCELLED, MeetingListStatus.PLANNED, MeetingListStatus.HELD);
		// Atölye Robotik is in both programs, with one meeting in each: the totals count both once.
		assertThat(AdminReportFigures.teams(content)).hasSize(2);
		assertThat(AdminReportFigures.meetings(content)).hasSize(5);
		assertThat(AdminReportFigures.months(content)).singleElement()
				.isEqualTo(new AdminReportFigures.Month(YearMonth.parse("2026-12"), 2, 2));
		assertThat(second.actions()).isEqualTo(new AdminReportContent.Actions(1, 0, 1, 1));
		assertThat(content.actions()).isEqualTo(new AdminReportContent.Actions(2, 1, 1, 1));
		assertThat(content.progressUpdates()).isEqualTo(3);
		assertThat(content.meetings()).noneMatch(row -> row.startsAt().toLocalDate().isBefore(FROM));

		assertThat(content.meetings()).extracting(AdminReportContent.MeetingRow::expertise)
				.containsExactly("Finansman, Yatırım", "Finansman, Yatırım", "", "", "", "Finansman, Yatırım");

		// The group session is one meeting of the longest length; the shared meeting counts once.
		assertThat(content.mentors()).singleElement().satisfies(row -> {
			assertThat(row.name()).isEqualTo("Oğuz Kılıç");
			assertThat(row.expertise()).isEqualTo("Finansman, Yatırım");
			assertThat(row.meetings()).isEqualTo(1);
			assertThat(row.minutes()).isEqualTo(60);
			assertThat(row.teams()).isEqualTo(2);
			assertThat(row.average()).isEqualTo(3.6);
			assertThat(row.ratings()).isEqualTo(5);
		});

		AdminReportContent.Ratings ratings = content.ratings();
		assertThat(ratings.menteeForms()).isEqualTo(2);
		assertThat(ratings.mentorForms()).isEqualTo(1);
		assertThat(ratings.menteeQuestions()).containsExactly(3.5, 4.0, 3.0, 4.0);
		assertThat(ratings.mentorQuestions()).containsExactly(4.0, 2.0);
		assertThat(ratings.menteeAverage()).isEqualTo(3.6);
		assertThat(ratings.menteeAnswers()).isEqualTo(5);
		assertThat(ratings.menteeHigh()).isEqualTo(3);
		assertThat(ratings.menteeSpread()).containsExactly(0, 1, 1, 2, 1);
		assertThat(ratings.heldMeetings()).isEqualTo(2);
		assertThat(ratings.ratedMeetings()).isEqualTo(2);
		assertThat(ratings.qualities()).extracting(AdminReportContent.Count::label)
				.containsExactly("Hazırlıklı", "Somut aksiyonlar belirlemek");

		assertThat(content.commentRows()).extracting(AdminReportContent.Comment::side,
				AdminReportContent.Comment::month, AdminReportContent.Comment::text)
				.containsExactly(
						tuple(MeetingFeedbackSide.MENTEE, YearMonth.parse("2026-12"), "Çok faydalıydı"),
						tuple(MeetingFeedbackSide.MENTOR, YearMonth.parse("2026-12"), "İyi hazırlanmışlardı"));

		assertThat(content.topics()).extracting(TopicRow::label, TopicRow::requests, TopicRow::accepted,
				TopicRow::held, TopicRow::minutes, TopicRow::average)
				.containsExactly(tuple("Finansman", 1, 1, 1, 60, 4.0), tuple("Pazarlama", 1, 0, 1, 45, 2.0));
		assertThat(content.labels()).extracting(TopicRow::label, TopicRow::requests, TopicRow::held,
				TopicRow::minutes, TopicRow::startups, TopicRow::average)
				.containsExactly(tuple("Yatırım", 1, 2, 60, 2, 3.6), tuple("Büyüme", 0, 1, 60, 1, 4.0));

		assertThat(content.homework()).extracting(AdminReportContent.HomeworkRow::title,
				AdminReportContent.HomeworkRow::teams, AdminReportContent.HomeworkRow::submitted,
				AdminReportContent.HomeworkRow::late, AdminReportContent.HomeworkRow::overdue,
				AdminReportContent.HomeworkRow::averageGrade)
				.containsExactly(tuple("Pazar analizi", 2, 0, 1, 1, 80.0), tuple("Tanışma formu", 1, 1, 0, 0, null));
	}

	@Test
	void leavesOutScoresAndCommentsWhenAsked() {
		stubScenario();

		AdminReportContent content = builder.build(ACTOR,
				new AdminReportBuilder.Request(List.of(atlas, kuzey), FROM, TO, null, false, false), NOW);

		assertThat(content.mentors()).singleElement().satisfies(row -> {
			assertThat(row.average()).isNull();
			assertThat(row.ratings()).isZero();
		});
		assertThat(content.topics()).allSatisfy(row -> assertThat(row.average()).isNull());
		assertThat(content.labels()).allSatisfy(row -> assertThat(row.average()).isNull());
		assertThat(content.commentRows()).isEmpty();
	}

	@Test
	void aProgramWithNothingInItAsksForNothingMore() {
		Program empty = program("Boş Program", false);

		AdminReportContent content = builder.build(ACTOR,
				new AdminReportBuilder.Request(List.of(empty), FROM, TO, null, true, true), NOW);

		assertThat(content.programs()).singleElement().satisfies(part -> {
			assertThat(part.teams()).isZero();
			assertThat(part.meetings()).isZero();
			assertThat(part.actions()).isEqualTo(new AdminReportContent.Actions(0, 0, 0, 0));
			assertThat(part.stages()).containsOnly(0);
		});
		assertThat(content.mentors()).isEmpty();
		assertThat(content.ratings().menteeAverage()).isNull();
		assertThat(content.labels()).isEmpty();
		verifyNoInteractions(organizationRepository, meetingFeedbackRepository, progressUpdateRepository,
				programAttendanceService, programMentorLabelAssignmentRepository);
	}

	private void stubScenario() {
		robotik.setSector(StartupSector.HARDWARE);
		oguz.getExpertise().addAll(List.of("Finansman", "Yatırım"));
		pending.setApprovalStatus(UserAccountStatus.PENDING);
		personal.setPersonal(true);
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(atlas.getId()))
				.thenReturn(startups(atlas, robotik, bulut, personal, pending));
		when(programStartupRepository.findByProgramIdOrderByCreatedAtAsc(kuzey.getId()))
				.thenReturn(startups(kuzey, robotik));
		when(organizationRepository.findAllById(List.of(robotik.getId(), bulut.getId(), personal.getId(),
				pending.getId()))).thenReturn(List.of(bulut, personal, robotik, pending));
		when(organizationRepository.findAllById(List.of(robotik.getId()))).thenReturn(List.of(robotik));

		MentorshipRequest finance = request(atlas, robotik, oguz, "Finansman", MentorshipRequestStatus.ACCEPTED,
				"Bir yatırım planı");
		// From before V82, which gave it a program.
		MentorshipRequest oldCalendar = MentorshipRequest.forCalendarMeeting(oguz, robotik, oguz, "Eski gündem");
		oldCalendar.setProgram(atlas);
		oldCalendar.setCreatedAt(at("2026-12-02T10:00"));
		MentorshipRequest marketing = request(atlas, bulut, leyla, " Pazarlama ", MentorshipRequestStatus.PENDING,
				null);
		when(mentorshipRequestRepository
				.findByProgramIdInAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAsc(
						eq(List.of(atlas.getId(), kuzey.getId())), eq(at("2026-12-01T00:00")),
						eq(at("2026-12-23T00:00"))))
				.thenReturn(List.of(finance, marketing, oldCalendar));

		finance.setMeetingMode(MeetingMode.ONLINE);
		finance.setAcceptedAt(at("2026-12-04T22:00"));
		when(programMentorRepository.findByProgramIdIn(List.of(atlas.getId(), kuzey.getId())))
				.thenReturn(List.of(membership(oguz, ProgramMentorStatus.ACCEPTED),
						membership(leyla, ProgramMentorStatus.ACCEPTED),
						membership(deniz, ProgramMentorStatus.PENDING)));

		Meeting withRequest = meeting(oguz, robotik, "2026-12-05T10:00", 60, MeetingStatus.COMPLETED);
		withRequest.setMentorshipRequest(finance);
		Meeting groupPart = meeting(oguz, bulut, "2026-12-05T10:00", 45, MeetingStatus.SCHEDULED);
		// Planned on the calendar: its request's support area is the agenda, which must not become a topic.
		groupPart.setMentorshipRequest(
				MentorshipRequest.forCalendarMeeting(oguz, bulut, oguz, "Ortaklarla yaşanan anlaşmazlık"));
		groupPart.setHeldConfirmedAt(at("2026-12-05T12:00"));
		Meeting unconfirmed = meeting(leyla, robotik, "2026-12-10T14:00", 60, MeetingStatus.SCHEDULED);
		Meeting cancelled = meeting(leyla, bulut, "2026-12-12T09:00", 30, MeetingStatus.CANCELLED);
		cancelled.setCancelCategory(MeetingCancelCategory.ILLNESS);
		Meeting planned = meeting(leyla, robotik, "2026-12-22T15:00", 30, MeetingStatus.SCHEDULED);
		Meeting before = meeting(oguz, robotik, "2026-11-20T10:00", 60, MeetingStatus.COMPLETED);
		when(programReportService.meetingsIn(atlas))
				.thenReturn(List.of(planned, cancelled, unconfirmed, groupPart, withRequest, before));
		when(programReportService.meetingsIn(kuzey)).thenReturn(List.of(withRequest));

		when(mentorshipRequestRepository.findByOrganizationIdInAndStatus(Set.of(bulut.getId()),
				MentorshipRequestStatus.ACCEPTED)).thenReturn(List.of(
						request(atlas, bulut, oguz, "Hukuk", MentorshipRequestStatus.ACCEPTED, null,
								at("2026-10-01T10:00")),
						request(atlas, bulut, oguz, "Pazarlama", MentorshipRequestStatus.ACCEPTED, null,
								at("2026-11-01T10:00"))));

		when(meetingFeedbackRepository.findByMeetingIdIn(Set.of(withRequest.getId(), groupPart.getId())))
				.thenReturn(List.of(
						feedback(withRequest, deniz, "2026-12-06T09:00",
								List.of("Somut aksiyonlar belirlemek", "Çok faydalıydı"), 5, 4, 3, 4),
						feedback(withRequest, oguz, "2026-12-05T18:00",
								List.of("Hazırlıklı", "İyi hazırlanmışlardı"), 4, 2),
						feedback(groupPart, user("Ece Yalın"), "2026-12-06T10:00", List.of(), 2, null, 6)));

		ProgramMentorLabel investing = new ProgramMentorLabel();
		investing.setId(UUID.randomUUID());
		investing.setProgramId(atlas.getId());
		investing.setName("Yatırım");
		ProgramMentorLabel growth = new ProgramMentorLabel();
		growth.setId(UUID.randomUUID());
		growth.setProgramId(kuzey.getId());
		growth.setName("Büyüme");
		when(programMentorLabelRepository.findByProgramIdInOrderByNameAsc(List.of(atlas.getId(), kuzey.getId())))
				.thenReturn(List.of(growth, investing));
		ProgramMentorLabelAssignment elsewhereToo = new ProgramMentorLabelAssignment();
		elsewhereToo.setLabelId(growth.getId());
		elsewhereToo.setProgramId(kuzey.getId());
		elsewhereToo.setMentorId(oguz.getId());
		when(programMentorLabelAssignmentRepository.findByProgramId(kuzey.getId())).thenReturn(List.of(elsewhereToo));
		ProgramMentorLabelAssignment labelled = new ProgramMentorLabelAssignment();
		labelled.setLabelId(investing.getId());
		labelled.setProgramId(atlas.getId());
		labelled.setMentorId(oguz.getId());
		ProgramMentorLabelAssignment gone = new ProgramMentorLabelAssignment();
		gone.setLabelId(UUID.randomUUID());
		gone.setProgramId(atlas.getId());
		gone.setMentorId(leyla.getId());
		when(programMentorLabelAssignmentRepository.findByProgramId(atlas.getId()))
				.thenReturn(List.of(labelled, gone));

		when(programAttendanceService.report(ACTOR, atlas.getId(), FROM, TO)).thenReturn(attendance());

		when(actionItemRepository.findByOrganizationIdInAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
				eq(Set.of(robotik.getId(), bulut.getId())), any(), any())).thenReturn(List.of(
						action(robotik, ActionItemStatus.OPEN, LocalDate.parse("2026-12-20")),
						action(bulut, ActionItemStatus.COMPLETED, null),
						action(bulut, ActionItemStatus.CANCELLED, null),
						processAssignment(robotik),
						homeworkCopy(robotik, new ProgramAssignment())));
		when(progressUpdateRepository.countByOrganizationIdInAndRecordedAtBetween(
				Set.of(robotik.getId(), bulut.getId()), FROM, TO)).thenReturn(3L);

		ProgramAssignment analysis = assignment("Pazar analizi", LocalDate.parse("2026-12-15"), "2026-11-25T10:00");
		ProgramAssignment intro = assignment("Tanışma formu", null, "2026-12-02T10:00");
		ProgramAssignment old = assignment("Eski ödev", LocalDate.parse("2026-11-01"), "2026-10-20T10:00");
		when(programAssignmentRepository.findByProgramIdOrderByCreatedAtDesc(atlas.getId()))
				.thenReturn(List.of(intro, analysis, old));
		ActionItem late = homeworkCopy(robotik, analysis);
		late.setSubmissionDocumentId(UUID.randomUUID());
		late.setSubmittedAt(at("2026-12-16T10:00"));
		late.setGradeScore(80);
		ActionItem missing = homeworkCopy(bulut, analysis);
		ActionItem elsewhere = homeworkCopy(personal, analysis);
		ActionItem done = homeworkCopy(robotik, intro);
		done.setStatus(ActionItemStatus.COMPLETED);
		when(actionItemRepository.findByProgramAssignmentIdIn(List.of(analysis.getId(), intro.getId())))
				.thenReturn(List.of(late, missing, elsewhere, done));
	}

	private static ProgramAttendanceReportResponse attendance() {
		return new ProgramAttendanceReportResponse(UUID.randomUUID(), FROM, TO, true,
				List.of(session(80), session(null), session(61)),
				List.of(participant(true), participant(true), participant(false)));
	}

	private static ProgramAttendanceReportResponse.Session session(Integer rate) {
		return new ProgramAttendanceReportResponse.Session(1, AttendanceSessionKind.WEEK, null, null, null, null, 0,
				0, rate);
	}

	private static ProgramAttendanceReportResponse.Participant participant(boolean current) {
		return new ProgramAttendanceReportResponse.Participant(UUID.randomUUID(), "Katılımcı", "", null, current,
				List.of(), 0);
	}

	private static Instant at(String local) {
		return LocalDateTime.parse(local).atZone(MeetingSlotTimes.APP_ZONE).toInstant();
	}

	private static Program program(String name, boolean attendance) {
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName(name);
		program.setStartDate(LocalDate.parse("2026-09-01"));
		program.setAttendanceEnabled(attendance);
		return program;
	}

	private ProgramMentor membership(AppUser mentor, ProgramMentorStatus status) {
		ProgramMentor membership = new ProgramMentor();
		membership.setProgramId(atlas.getId());
		membership.setMentorId(mentor.getId());
		membership.setStatus(status);
		return membership;
	}

	private static AppUser user(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		user.setStatus(UserAccountStatus.APPROVED);
		return user;
	}

	private static Organization team(String name, StartupMaturity maturity, AppUser founder) {
		Organization team = new Organization();
		team.setId(UUID.randomUUID());
		team.setName(name);
		team.setMaturity(maturity);
		team.setFounder(founder);
		return team;
	}

	private static List<ProgramStartup> startups(Program program, Organization... teams) {
		return Arrays.stream(teams).map(team -> {
			ProgramStartup startup = new ProgramStartup();
			startup.setProgramId(program.getId());
			startup.setOrganizationId(team.getId());
			return startup;
		}).toList();
	}

	private static MentorshipRequest request(Program program, Organization team, AppUser mentor, String area,
			MentorshipRequestStatus status, String outcome) {
		return request(program, team, mentor, area, status, outcome, at("2026-12-03T10:00"));
	}

	private static MentorshipRequest request(Program program, Organization team, AppUser mentor, String area,
			MentorshipRequestStatus status, String outcome, Instant createdAt) {
		MentorshipRequest request = new MentorshipRequest();
		request.setId(UUID.randomUUID());
		request.setProgram(program);
		request.setOrganization(team);
		request.setMentor(mentor);
		request.setSupportArea(area);
		request.setStatus(status);
		request.setExpectedOutcome(outcome);
		request.setCreatedAt(createdAt);
		return request;
	}

	private static Meeting meeting(AppUser mentor, Organization team, String at, int minutes, MeetingStatus status) {
		Meeting meeting = new Meeting();
		meeting.setId(UUID.randomUUID());
		meeting.setMentor(mentor);
		meeting.setOrganization(team);
		meeting.setScheduledAt(at(at));
		meeting.setDurationMinutes(minutes);
		meeting.setStatus(status);
		return meeting;
	}

	private static MeetingFeedback feedback(Meeting meeting, AppUser author, String at, List<String> benefits,
			Integer... ratings) {
		MeetingFeedback feedback = new MeetingFeedback();
		feedback.setMeeting(meeting);
		feedback.setAuthor(author);
		feedback.setCreatedAt(at(at));
		feedback.getBenefits().addAll(benefits);
		feedback.getRatings().addAll(Arrays.asList(ratings));
		return feedback;
	}

	private static ActionItem action(Organization team, ActionItemStatus status, LocalDate due) {
		ActionItem item = new ActionItem();
		item.setId(UUID.randomUUID());
		item.setOrganization(team);
		item.setStatus(status);
		item.setDueDate(due);
		return item;
	}

	private static ActionItem processAssignment(Organization team) {
		ActionItem item = action(team, ActionItemStatus.OPEN, null);
		item.setProcessAssignment(true);
		return item;
	}

	private static ActionItem homeworkCopy(Organization team, ProgramAssignment assignment) {
		ActionItem item = action(team, ActionItemStatus.OPEN, null);
		item.setProgramAssignment(assignment);
		return item;
	}

	private ProgramAssignment assignment(String title, LocalDate due, String createdAt) {
		ProgramAssignment assignment = new ProgramAssignment();
		assignment.setId(UUID.randomUUID());
		assignment.setProgramId(atlas.getId());
		assignment.setTitle(title);
		assignment.setDueDate(due);
		assignment.setCreatedAt(at(createdAt));
		return assignment;
	}
}
