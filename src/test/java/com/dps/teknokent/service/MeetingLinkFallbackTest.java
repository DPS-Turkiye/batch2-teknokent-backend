package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateMeetingBatchRequest;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.dto.requests.LogMeetingRequest;
import com.dps.teknokent.dto.requests.MeetingRecipient;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;

import jakarta.persistence.EntityManager;

/** Menton makes every link; people add one only when it is missing close to the start. */
@SpringBootTest
@Transactional
class MeetingLinkFallbackTest {

	private static final String LINK = "https://meet.google.com/fal-lbac-kay";
	private static final String MENTONS = "https://meet.google.com/men-tonm-ade";

	@Autowired
	private MeetingService meetingService;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private EntityManager entityManager;

	private final Instant soon = Instant.now().plus(Duration.ofMinutes(20)).truncatedTo(ChronoUnit.SECONDS);
	private Organization team;
	private Organization otherTeam;
	private AppUser mentor;
	private AppUser member;
	private AppUser outsider;

	@BeforeEach
	void setUp() {
		team = organization("Döngü");
		otherTeam = organization("Vega");
		mentor = user("Leyla Aksoy", UserRole.MENTOR, null);
		member = user("Deniz Ak", UserRole.MENTEE, team);
		outsider = user("Ece Su", UserRole.MENTEE, otherTeam);
	}

	@Test
	void theMentorOrAMemberOfTheTeamAddsAMissingLink() {
		Meeting first = meeting(team, mentor, soon, null);
		Meeting second = meeting(team, mentor, soon.minusSeconds(600), null);
		Meeting teamsOwn = meeting(team, null, soon, null);

		assertThat(add(first, mentor, LINK)).isEqualTo(LINK);
		assertThat(add(second, member, "https://meet.google.com/sec-ondr-oom?authuser=1"))
				.isEqualTo("https://meet.google.com/sec-ondr-oom");
		assertThat(add(teamsOwn, member, "tea-msow-nro")).isEqualTo("https://meet.google.com/tea-msow-nro");
	}

	@Test
	void nobodyElseMayNotEvenAnAdmin() {
		Meeting meeting = meeting(team, mentor, soon, null);

		for (AppUser stranger : List.of(outsider, user("Kemal", UserRole.MENTOR, null),
				user("Yönetici", UserRole.ADMIN, null))) {
			assertThatThrownBy(() -> add(meeting, stranger, LINK)).isInstanceOfSatisfying(
					ResponseStatusException.class,
					error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		}
		assertThat(linkOf(meeting)).isNull();
	}

	@Test
	void itOpensHalfAnHourBeforeTheStartAndClosesWithTheMeeting() {
		// Finer than the database keeps, as the clock gives it on Linux.
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusNanos(1);
		Meeting early = meeting(team, mentor, now.plus(Duration.ofMinutes(31)), null);
		Meeting running = meeting(team, mentor, now.minus(Duration.ofMinutes(40)), null);
		Meeting over = meeting(team, mentor, now.minus(Duration.ofMinutes(46)), null);

		refused(() -> add(early, mentor, LINK));
		refused(() -> add(over, mentor, LINK));
		assertThat(add(running, mentor, LINK)).isEqualTo(LINK);
	}

	@Test
	void aLinkIsNeverReplacedOrRemovedButComesBackUnchangedWithOtherEdits() {
		Meeting meeting = meeting(team, mentor, soon, MENTONS);

		refused(() -> add(meeting, mentor, LINK));
		refused(() -> add(meeting, member, LINK));
		refused(() -> add(meeting, mentor, ""));

		assertThat(meetingService.update(meeting.getId(), member.getId(),
				new UpdateMeetingRequest("Not", null, null, null, MENTONS, null)).notes()).isEqualTo("Not");
		assertThat(linkOf(meeting)).isEqualTo(MENTONS);
	}

	@Test
	void cancelledAndInPersonMeetingsTakeNone() {
		Meeting cancelled = meeting(team, mentor, soon, null);
		cancelled.setStatus(MeetingStatus.CANCELLED);
		Meeting inPerson = meeting(team, mentor, soon.plusSeconds(60), null);
		inPerson.setMentorshipRequest(request(MeetingMode.IN_PERSON));
		meetingRepository.saveAllAndFlush(List.of(cancelled, inPerson));

		refused(() -> add(cancelled, mentor, LINK));
		refused(() -> add(inPerson, mentor, LINK));
	}

	@Test
	void onlyGoogleMeetLinksAreTakenAndTheStoredOneAlwaysLeadsToGoogle() {
		Meeting meeting = meeting(team, mentor, soon, null);

		refused(() -> add(meeting, mentor, "https://zoom.us/j/123456789"));
		refused(() -> add(meeting, mentor, "javascript:alert(1)"));
		assertThat(add(meeting, mentor, "https://meet.google.com.example.org/fal-lbac-kay")).isEqualTo(LINK);
	}

	@Test
	void theRoomOfAnyOtherMeetingIsRefused() {
		Instant lastWeek = soon.minus(Duration.ofDays(7));
		meeting(otherTeam, user("Kemal", UserRole.MENTOR, null), lastWeek, "https://meet.google.com/Ano-ther-tea");
		meeting(otherTeam, mentor, lastWeek, "https://meet.google.com/myo-ther-tea?authuser=2");
		Meeting meeting = meeting(team, mentor, soon, null);

		for (AppUser caller : List.of(member, mentor)) {
			assertThatThrownBy(() -> add(meeting, caller, "https://meet.google.com/ano-ther-tea"))
					.isInstanceOf(ConflictException.class);
			assertThatThrownBy(() -> add(meeting, caller, "https://meet.google.com/myo-ther-tea"))
					.isInstanceOf(ConflictException.class);
		}
		assertThat(linkOf(meeting)).isNull();
	}

	@Test
	void everyOpenCopyOfTheSessionGetsTheSameLink() {
		Meeting own = planned(meeting(team, mentor, soon, null));
		Meeting otherTeams = planned(meeting(otherTeam, mentor, soon, null));
		Meeting guests = meetingRepository.saveAndFlush(own.copyFor(team, user("Kemal", UserRole.MENTOR, null)));
		Meeting cancelled = planned(meeting(organization("Atlas"), mentor, soon, null));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		meetingRepository.saveAndFlush(cancelled);

		add(guests, guests.getMentor(), LINK);

		assertThat(List.of(own, otherTeams, guests)).extracting(this::linkOf).containsOnly(LINK);
		assertThat(linkOf(cancelled)).isNull();
	}

	@Test
	void whenMentonsLinkArrivesAtTheSameMomentEveryCopyKeepsThatOne() {
		Meeting own = planned(meeting(team, mentor, soon, null));
		Meeting otherTeams = planned(meeting(otherTeam, mentor, soon, null));
		// The job writes past this transaction's copies, which still show no link.
		entityManager.createNativeQuery("update meeting set meet_link = ?1 where id = ?2")
				.setParameter(1, MENTONS)
				.setParameter(2, own.getId())
				.executeUpdate();

		assertThat(add(own, mentor, LINK)).isEqualTo(MENTONS);
		assertThat(List.of(own, otherTeams)).extracting(this::linkOf).containsOnly(MENTONS);
	}

	@Test
	void aCancelThatArrivesAtTheSameMomentIsNotUndone() {
		Meeting own = planned(meeting(team, mentor, soon, null));
		Meeting otherTeams = planned(meeting(otherTeam, mentor, soon, null));
		entityManager.createNativeQuery("update meeting set status = 'CANCELLED' where id = ?1")
				.setParameter(1, own.getId())
				.executeUpdate();

		add(otherTeams, mentor, LINK);

		assertThat(linkOf(otherTeams)).isEqualTo(LINK);
		assertThat(linkOf(own)).isNull();
		assertThat(meetingRepository.findById(own.getId()).orElseThrow().getStatus())
				.isEqualTo(MeetingStatus.CANCELLED);
		refused(() -> add(own, mentor, LINK));
	}

	@Test
	void aTeamThatMeetsInPersonGetsNoLinkFromTheOnlineTeams() {
		Meeting inPerson = planned(meeting(team, mentor, soon, null));
		inPerson.setMentorshipRequest(request(MeetingMode.IN_PERSON));
		meetingRepository.saveAndFlush(inPerson);
		Meeting online = planned(meeting(otherTeam, mentor, soon, null));

		add(online, mentor, LINK);

		assertThat(linkOf(online)).isEqualTo(LINK);
		assertThat(linkOf(inPerson)).isNull();
	}

	@Test
	void aMeetingWhoseRecordingIsHiddenGetsNoOtherRoom() {
		Meeting hidden = meeting(team, mentor, soon, null);
		entityManager.createQuery("update Meeting m set m.recordingBlockedAt = :at where m.id = :id")
				.setParameter("at", Instant.now())
				.setParameter("id", hidden.getId())
				.executeUpdate();

		assertThatThrownBy(() -> add(hidden, mentor, LINK)).isInstanceOf(ConflictException.class);
	}

	@Test
	void theMeetingFormOfARequestAddsAMissingLinkToo() {
		Meeting meeting = meeting(team, mentor, soon, null);
		MentorshipRequest accepted = request(MeetingMode.ONLINE);
		meeting.setMentorshipRequest(accepted);
		meetingRepository.saveAndFlush(meeting);

		meetingService.logMeeting(accepted.getId(), new LogMeetingRequest(mentor.getId(), soon, 45, null,
				"Hazırlık notu", null, MeetingStatus.SCHEDULED, LINK, null));

		assertThat(linkOf(meeting)).isEqualTo(LINK);
	}

	@Test
	void aNewMeetingWithAMentorTakesNoLink() {
		MentorshipRequest accepted = request(MeetingMode.ONLINE);
		Instant at = soon.plus(Duration.ofDays(3));

		refused(() -> meetingService.create(mentor.getId(), new CreateMeetingRequest(team.getId(), mentor.getId(), at,
				45, null, null, null, LINK, MeetingStatus.SCHEDULED, false, null)));
		refused(() -> meetingService.createBatch(mentor.getId(), new CreateMeetingBatchRequest(at, 45, null, LINK,
				false, null, List.of(new MeetingRecipient(null, null, team.getId())), null)));
		refused(() -> meetingService.logMeeting(accepted.getId(), new LogMeetingRequest(mentor.getId(), at, 45, null,
				null, null, MeetingStatus.SCHEDULED, LINK, false)));
	}

	@Test
	void anImportedEventKeepsItsLinkButNotAStreetAddress() {
		assertThat(imported("https://zoom.us/j/123456789")).isEqualTo("https://zoom.us/j/123456789");
		assertThat(imported("Teknokent B Blok 204")).isNull();
		assertThat(imported("javascript:alert(1)")).isNull();
		assertThat(imported(null)).isNull();
	}

	private @Nullable String imported(@Nullable String link) {
		return meetingService.create(member.getId(), new CreateMeetingRequest(null, null, soon, 45, "Etkinlik", null,
				null, link, MeetingStatus.SCHEDULED, false, null)).meetLink();
	}

	private @Nullable String add(Meeting meeting, AppUser caller, String link) {
		return meetingService.update(meeting.getId(), caller.getId(),
				new UpdateMeetingRequest(null, null, null, null, link, null)).meetLink();
	}

	private static void refused(ThrowingCallable call) {
		assertThatThrownBy(call).isInstanceOf(InvalidRequestException.class);
	}

	private @Nullable String linkOf(Meeting meeting) {
		entityManager.flush();
		entityManager.clear();
		return meetingRepository.findById(meeting.getId()).orElseThrow().getMeetLink();
	}

	private Meeting planned(Meeting meeting) {
		meeting.setCreatedBy(mentor);
		return meetingRepository.saveAndFlush(meeting);
	}

	private Meeting meeting(Organization of, @Nullable AppUser with, Instant at, @Nullable String link) {
		Meeting meeting = new Meeting();
		meeting.setOrganization(of);
		meeting.setMentor(with);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(45);
		meeting.setStatus(MeetingStatus.SCHEDULED);
		meeting.setMeetLink(link);
		return meetingRepository.saveAndFlush(meeting);
	}

	private MentorshipRequest request(MeetingMode mode) {
		MentorshipRequest request = new MentorshipRequest();
		request.setRequester(member);
		request.setOrganization(team);
		request.setMentor(mentor);
		request.setRequestedForName("Döngü");
		request.setSupportArea("Finans");
		request.setSummary("Finans");
		request.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		request.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		request.setMeetingMode(mode);
		request.setStatus(MentorshipRequestStatus.ACCEPTED);
		return requestRepository.saveAndFlush(request);
	}

	private AppUser user(String name, UserRole role, @Nullable Organization of) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@fallback.test");
		user.setRole(role);
		user.setOrganization(of);
		return userRepository.saveAndFlush(user);
	}

	private Organization organization(String name) {
		Organization organization = new Organization();
		organization.setName(name);
		return organizationRepository.saveAndFlush(organization);
	}
}
