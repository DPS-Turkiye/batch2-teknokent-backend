package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.MeetingAssistantShareKind;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.domain.RecordingConsentKind;
import com.dps.teknokent.domain.RecordingConsentState;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.provider.ProviderBotResponse;
import com.dps.teknokent.dto.provider.ProviderBotStatusResponse;
import com.dps.teknokent.dto.provider.ProviderBotSummary;
import com.dps.teknokent.dto.provider.ProviderRunningBot;
import com.dps.teknokent.dto.provider.ProviderTranscriptResponse;
import com.dps.teknokent.dto.provider.ProviderTranscriptSegment;
import com.dps.teknokent.dto.requests.AddBotRequest;
import com.dps.teknokent.dto.requests.AnswerRecordingConsentRequest;
import com.dps.teknokent.dto.requests.CreateMeetingTodoRequest;
import com.dps.teknokent.dto.requests.PublishMeetingAssistantShareRequest;
import com.dps.teknokent.dto.requests.UpdateMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingAssistantShareResponse;
import com.dps.teknokent.dto.responses.MeetingReportActionItem;
import com.dps.teknokent.dto.responses.MeetingTodoResponse;
import com.dps.teknokent.dto.responses.RecordingConsentMeetingResponse;
import com.dps.teknokent.dto.responses.RecordingConsentResponse;
import com.dps.teknokent.dto.responses.TranscriptSegmentResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Notification;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.RecordingConsent;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.MeetingRepository;
import com.dps.teknokent.repository.RecordingConsentRepository;

import jakarta.persistence.EntityManager;

/** Who has to agree before the meeting assistant records, and every way its bot can get into a room. */
@SpringBootTest(properties = "meeting.transcript-bot.consent-text-version=" + RecordingConsentFlowTest.TEXT)
@Transactional
class RecordingConsentFlowTest {

	static final String TEXT = "test-text-1";
	private static final String ROOM = "con-sent-abc";
	private static final String LINK = "https://meet.google.com/" + ROOM;

	@Autowired
	private RecordingConsentService consentService;
	@Autowired
	private RecordingConsentEnforcer enforcer;
	@Autowired
	private MeetingTranscriptBotDispatcher dispatcher;
	@Autowired
	private MeetingTranscriptBotWatchdog watchdog;
	@Autowired
	private MeetingRecordingFinisher finisher;
	@Autowired
	private AssistantService assistantService;
	@Autowired
	private MeetingService meetingService;
	@Autowired
	private MeetingAssistantShareService shareService;
	@Autowired
	private MeetingNoteService noteService;
	@Autowired
	private AssistantMeetingAccessService accessService;
	@Autowired
	private MeetingRepository meetingRepository;
	@Autowired
	private RecordingConsentRepository consentRepository;
	@Autowired
	private EntityManager entityManager;
	@MockitoBean
	private MeetingProviderClient provider;
	@MockitoBean
	private TranscriptCleanupService cleanup;
	@MockitoBean
	private MeetingReportService reports;
	/** Not configured, so transcripts are kept in the database. */
	@MockitoBean
	private ObjectStorage storage;

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
	private AppUser mentor;
	private AppUser founder;
	private AppUser member;
	private Organization team;
	private Meeting meeting;

	@BeforeEach
	void aRecordedMeetingThatIsAboutToStart() {
		team = team("Ada Robotik");
		mentor = user("Mentor Bir", UserRole.MENTOR, null);
		founder = user("Kurucu Bir", UserRole.MENTEE, team);
		member = user("Üye Bir", UserRole.MENTEE, team);
		meeting = meeting(mentor, team, now.plus(1, ChronoUnit.MINUTES));
		when(provider.sendBot(any(), any(), any())).thenReturn(new ProviderBotResponse("1", "joining", "Mentor Bot"));
		when(provider.getRunningBots()).thenReturn(new ProviderBotStatusResponse(List.of()));
		when(cleanup.clean(any())).thenAnswer(call -> call.getArgument(0));
	}

	@Test
	void everyApprovedParticipantIsAskedOnce() {
		AppUser notApproved = user("Bekleyen Bir", UserRole.MENTEE, team);
		notApproved.setStatus(UserAccountStatus.PENDING);

		enforcer.askParticipants(now);
		enforcer.askParticipants(now.plusSeconds(30));

		for (AppUser asked : List.of(mentor, founder, member)) {
			assertThat(notificationsOf(asked)).containsExactly("Toplantı asistanı için yanıtın bekleniyor");
			assertThat(consentService.findOpen(asked.getId()))
					.extracting(RecordingConsentMeetingResponse::meetingId)
					.containsExactly(meeting.getId());
		}
		assertThat(notificationsOf(notApproved)).isEmpty();
	}

	@Test
	void nobodyIsAskedAboutAMeetingWithoutTheAssistantOrOneThatIsOver() {
		meeting.setTranscribeRequested(false);
		meeting(mentor, team, now.minus(3, ChronoUnit.HOURS));

		enforcer.askParticipants(now);

		assertThat(consentRepository.findAll()).isEmpty();
	}

	@Test
	void theBotGoesOutOnceEveryoneAgrees() {
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);
		assertThat(dispatch()).isZero();

		assertThat(say(member, RecordingConsentKind.ACCEPTED).state()).isEqualTo(RecordingConsentState.AGREED);

		assertThat(dispatch()).isEqualTo(1);
		assertThat(notificationsOf(mentor)).containsExactly("Toplantı asistanı görüşmeye katılacak");
	}

	@Test
	void noAnswerKeepsTheBotOutOnEveryPath() {
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);

		theBotIsKeptOutOnEveryPath();
	}

	@Test
	void aNoKeepsTheBotOutOnEveryPathAndTheMentorIsTold() {
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);
		say(member, RecordingConsentKind.DECLINED);

		theBotIsKeptOutOnEveryPath();
		assertThat(notificationsOf(mentor)).containsExactly("Toplantı asistanı görüşmeye katılmayacak");
		assertThat(notificationsOf(founder)).isEmpty();
	}

	@Test
	void aYesTakenBackKeepsTheBotOutOnEveryPath() {
		everyoneAgrees();
		say(member, RecordingConsentKind.WITHDRAWN);

		theBotIsKeptOutOnEveryPath();
	}

	@Test
	void aGuestWithoutAnAccountKeepsTheBotOutOnEveryPath() {
		say(founder, RecordingConsentKind.ACCEPTED);
		say(member, RecordingConsentKind.ACCEPTED);
		RecordingConsentResponse after = consentService.answer(meeting.getId(), mentor.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, TEXT, true, true));

		assertThat(after.state()).isEqualTo(RecordingConsentState.REFUSED);
		assertThat(after.guestsExpected()).isTrue();
		assertThat(after.myGuestsExpected()).isTrue();
		assertThat(consentService.find(meeting.getId(), member.getId()).myGuestsExpected()).isFalse();
		theBotIsKeptOutOnEveryPath();
	}

	@Test
	void someoneWhoIsNotComingIsNotWaitedForUntilTheyComeAfterAll() {
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);
		assertThat(say(member, RecordingConsentKind.NOT_ATTENDING).state()).isEqualTo(RecordingConsentState.AGREED);

		// Still in their list, so Join can ask them again.
		assertThat(consentService.findOpen(member.getId()))
				.extracting(RecordingConsentMeetingResponse::myAnswer)
				.containsExactly(RecordingConsentKind.NOT_ATTENDING);

		RecordingConsentResponse joining = say(member, RecordingConsentKind.PENDING);

		assertThat(joining.state()).isEqualTo(RecordingConsentState.WAITING);
		assertThat(consentService.findOpen(member.getId())).hasSize(1);
		theBotIsKeptOutOnEveryPath();
	}

	@Test
	void aMeetingNobodySaidYesToIsNotRecorded() {
		say(mentor, RecordingConsentKind.NOT_ATTENDING);
		say(founder, RecordingConsentKind.NOT_ATTENDING);

		assertThat(say(member, RecordingConsentKind.NOT_ATTENDING).state()).isEqualTo(RecordingConsentState.WAITING);
		theBotIsKeptOutOnEveryPath();
	}

	@Test
	void sendingTheBotNowWorksOnceEveryoneAgreed() {
		everyoneAgrees();

		assistantService.addAdHocBot(founder.getId(), new AddBotRequest(LINK));

		verify(provider).sendBot("google_meet", ROOM, LINK);
	}

	@Test
	void theLastYesDuringTheMeetingStillBringsTheBot() {
		meeting.setScheduledAt(now.minus(10, ChronoUnit.MINUTES));
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);
		assertThat(dispatch()).isZero();

		say(member, RecordingConsentKind.ACCEPTED);

		assertThat(dispatch()).isEqualTo(1);
	}

	@Test
	void withdrawingDuringTheMeetingTakesTheBotOutAndStoresNothing() {
		runningWithItsBot();

		RecordingConsentResponse after = say(member, RecordingConsentKind.DECLINED);
		enforcer.recallBotsWithoutConsent(now);
		noBotRuns();
		watchdog.closeFinishedMeetings(now.plus(10, ChronoUnit.MINUTES));

		assertThat(after.state()).isEqualTo(RecordingConsentState.WITHDRAWN);
		assertThat(after.myAnswer()).isEqualTo(RecordingConsentKind.WITHDRAWN);
		verify(provider).stopBot("google_meet", ROOM);
		Meeting stored = reloaded(meeting);
		assertThat(stored.getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
		assertThat(stored.getBotDispatchedAt()).isNull();
		assertThat(shareService.storeGeneratedTranscript(meeting.getId(), heard())).isFalse();
		assertThat(assistantService.getTranscript(mentor.getId(), "google_meet", ROOM).segments()).isEmpty();
		assertThatThrownBy(() -> say(member, RecordingConsentKind.ACCEPTED)).isInstanceOf(ConflictException.class);
		assertThat(dispatch()).isZero();
	}

	@Test
	void withdrawingAfterTheMeetingHidesTheNotesFromEveryoneWithoutDeletingThem() {
		runningWithItsBot();
		assertThat(shareService.storeGeneratedTranscript(meeting.getId(), heard())).isTrue();
		reloaded(meeting).setStatus(MeetingStatus.COMPLETED);
		assertThat(shareService.find(meeting.getId(), team.getId(), founder.getId()).transcript()).isNotNull();

		say(member, RecordingConsentKind.WITHDRAWN);

		for (AppUser reader : List.of(mentor, founder, member)) {
			MeetingAssistantShareResponse seen = shareService.find(meeting.getId(), null, reader.getId());
			assertThat(seen.consentMissing()).isTrue();
			assertThat(seen.transcript()).isNull();
		}
		assertThat(
				entityManager.createQuery("select s.transcript from MeetingAssistantShare s where s.meeting.id = :id")
						.setParameter("id", meeting.getId()).getSingleResult())
				.isNotNull();
		assertThatThrownBy(() -> shareService.publish(meeting.getId(), new PublishMeetingAssistantShareRequest(
				mentor.getId(), MeetingAssistantShareKind.TRANSCRIPT, null, null)))
				.isInstanceOf(ConflictException.class);
		assertThat(notificationsOf(mentor)).contains("Toplantı asistanı onayı geri alındı");
		assertThat(consentService.findGiven(member.getId())).isEmpty();
	}

	@Test
	void theReportsTasksAreHiddenWithItButTheTeamsOwnStay() {
		runningWithItsBot();
		noteService.createTodo(meeting.getId(), founder.getId(),
				new CreateMeetingTodoRequest(null, null, "Kendi işimiz"));
		noteService.addReportActionItems(meeting.getId(),
				List.of(new MeetingReportActionItem("Üye Bir", "Sunumu gönder", null)));
		assertThat(todosSeenBy(mentor)).hasSize(2);

		say(member, RecordingConsentKind.WITHDRAWN);

		assertThat(todosSeenBy(mentor)).containsExactly("Kendi işimiz");
		assertThat(todosSeenBy(founder)).containsExactly("Kendi işimiz");
	}

	/** They were heard before they could answer, so completing the meeting must not open what the bot wrote. */
	@Test
	void aNoFromSomeoneWhoCameAfterAllKeepsTheRecordingHiddenOnceTheMeetingIsCompleted() {
		meeting.setScheduledAt(now.minus(10, ChronoUnit.MINUTES));
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);
		say(member, RecordingConsentKind.NOT_ATTENDING);
		meeting = reloaded(meeting);
		meeting.setBotDispatchedAt(now.minus(9, ChronoUnit.MINUTES));
		botRuns();
		assertThat(liveLines()).isEqualTo(1);

		say(member, RecordingConsentKind.DECLINED);
		reloaded(meeting).setStatus(MeetingStatus.COMPLETED);
		entityManager.flush();

		assertThat(liveLines()).isZero();
		assertThat(shareService.storeGeneratedTranscript(meeting.getId(), heard())).isFalse();
		assertThat(shareService.find(meeting.getId(), null, mentor.getId()).consentMissing()).isTrue();
	}

	@Test
	void whatWasHiddenForAMissingAnswerIsShownOnceEveryoneAgrees() {
		runningWithItsBot();
		say(founder, RecordingConsentKind.NOT_ATTENDING);
		say(founder, RecordingConsentKind.PENDING);
		assertThat(consentService.isHidden(meeting.getId())).isTrue();

		say(founder, RecordingConsentKind.ACCEPTED);

		assertThat(consentService.isHidden(meeting.getId())).isFalse();
		assertThat(liveLines()).isEqualTo(1);
	}

	/** Someone joins the team, or the start is corrected, between the meeting and its notes. */
	@Test
	void aChangeAfterTheMeetingDoesNotCostTheNotesEveryoneAgreedTo() {
		runningWithItsBot();
		meeting = reloaded(meeting);
		meeting.setStatus(MeetingStatus.COMPLETED);
		meeting.setScheduledAt(now.minus(8, ChronoUnit.MINUTES));
		user("Yeni Üye", UserRole.MENTEE, team);
		entityManager.flush();

		assertThat(shareService.storeGeneratedTranscript(meeting.getId(), heard())).isTrue();
		assertThat(shareService.find(meeting.getId(), null, founder.getId()).consentMissing()).isFalse();
	}

	@Test
	void anAgreedMeetingLetsNoBotIntoTheRoomBeforeOrAfterItsTime() {
		for (Instant start : List.of(now.plus(2, ChronoUnit.DAYS), now.minus(3, ChronoUnit.HOURS))) {
			meeting.setScheduledAt(start);
			if (start.isAfter(now)) {
				everyoneAgrees();
			} else {
				agreedBack(start);
			}
			entityManager.flush();

			assertThatThrownBy(() -> assistantService.addAdHocBot(founder.getId(), new AddBotRequest(LINK, true)))
					.isInstanceOf(ConflictException.class);
		}
		verify(provider, never()).sendBot(any(), any(), any());
	}

	/** They agreed to an earlier text and say no to the new one: that is an answer to the new one. */
	@Test
	void aNoToANewTextIsStoredForThatText() {
		everyoneAgrees();
		RecordingConsentService withNewText = serviceWithText("test-text-2");

		RecordingConsentResponse after = withNewText.answer(meeting.getId(), member.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.DECLINED, "test-text-2", false, true));

		assertThat(after.state()).isEqualTo(RecordingConsentState.REFUSED);
		assertThat(after.myAnswer()).isEqualTo(RecordingConsentKind.DECLINED);
		assertThat(after.canWithdraw()).isFalse();
		assertThat(withNewText.findOpen(member.getId())).isEmpty();
	}

	@Test
	void aMeetingWeeksAwayIsNotAskedAboutYet() {
		meeting.setScheduledAt(now.plus(20, ChronoUnit.DAYS));
		entityManager.flush();

		enforcer.askParticipants(now);

		assertThat(consentRepository.findAll()).isEmpty();
	}

	@Test
	void someoneWhoLeftTheTeamCanStillWithdraw() {
		runningWithItsBot();
		reloaded(meeting).setStatus(MeetingStatus.COMPLETED);
		entityManager.find(AppUser.class, member.getId()).setOrganization(null);
		entityManager.flush();

		assertThat(consentService.findGiven(member.getId())).hasSize(1);
		assertThat(say(member, RecordingConsentKind.WITHDRAWN).state()).isEqualTo(RecordingConsentState.WITHDRAWN);
	}

	@Test
	void aChangeOfMindBeforeTheMeetingCanBeChangedBack() {
		meeting.setScheduledAt(now.plus(2, ChronoUnit.DAYS));
		everyoneAgrees();
		say(member, RecordingConsentKind.DECLINED);

		assertThat(say(member, RecordingConsentKind.ACCEPTED).state()).isEqualTo(RecordingConsentState.AGREED);
		assertThat(consentRepository.findByUserIdOrderByRecordedAtAsc(member.getId()))
				.extracting("kind")
				.containsExactly(RecordingConsentKind.ACCEPTED, RecordingConsentKind.WITHDRAWN,
						RecordingConsentKind.ACCEPTED);
	}

	/** The bot of one meeting is still in the room when the next team, which was never asked, comes in. */
	@Test
	void theNextMeetingInTheRoomSendsThePreviousOnesBotAwayAndStaysOpen() {
		meeting.setScheduledAt(now.minus(61, ChronoUnit.MINUTES));
		everyoneAgrees();
		meeting.setBotDispatchedAt(now.minus(63, ChronoUnit.MINUTES));
		Organization otherTeam = team("İkinci Takım");
		user("Başka Kurucu", UserRole.MENTEE, otherTeam);
		Meeting next = meeting(mentor, otherTeam, now.minus(1, ChronoUnit.MINUTES));
		botRuns();

		enforcer.recallBotsWithoutConsent(now);
		noBotRuns();
		List<UUID> closed = meetingService.markBotStopped(ROOM);

		verify(provider).stopBot("google_meet", ROOM);
		assertThat(closed).doesNotContain(next.getId());
		assertThat(reloaded(next).getStatus()).isEqualTo(MeetingStatus.SCHEDULED);
	}

	/** The next meeting agreed, but the one still on in the same room did not. */
	@Test
	void theBotWaitsWhileAMeetingWithoutConsentIsStillOnInTheRoom() {
		everyoneAgrees();
		Organization otherTeam = team("Önceki Takım");
		user("Önceki Kurucu", UserRole.MENTEE, otherTeam);
		meeting(mentor, otherTeam, now.minus(40, ChronoUnit.MINUTES));

		assertThat(dispatch()).isZero();
	}

	@Test
	void aSessionWithTwoTeamsNeedsBothAndTheMentorAnswersOnce() {
		Organization otherTeam = team("İkinci Takım");
		AppUser otherFounder = user("Başka Kurucu", UserRole.MENTEE, otherTeam);
		Meeting copy = meeting(mentor, otherTeam, meeting.getScheduledAt());
		everyoneAgrees();
		assertThat(dispatch()).isZero();

		RecordingConsentResponse after = consentService.answer(copy.getId(), otherFounder.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, TEXT, false, true));

		assertThat(after.state()).isEqualTo(RecordingConsentState.AGREED);
		assertThat(dispatch()).isEqualTo(1);
	}

	@Test
	void aMovedMeetingAsksAgain() {
		everyoneAgrees();
		meeting.setScheduledAt(now.plus(1, ChronoUnit.DAYS));
		entityManager.flush();

		enforcer.askParticipants(now);

		assertThat(consentService.find(meeting.getId(), member.getId()).state())
				.isEqualTo(RecordingConsentState.WAITING);
		assertThat(consentService.findOpen(member.getId())).hasSize(1);
	}

	@Test
	void anAnswerToAnotherTextIsRefusedAndAnOlderOneNoLongerCounts() {
		assertThatThrownBy(() -> consentService.answer(meeting.getId(), member.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, "older-text", false, true)))
				.isInstanceOf(ConflictException.class);
		everyoneAgrees();

		RecordingConsentService withNewText = serviceWithText("test-text-2");

		assertThat(withNewText.find(meeting.getId(), member.getId()).state()).isEqualTo(RecordingConsentState.WAITING);
		assertThat(withNewText.find(meeting.getId(), member.getId()).canWithdraw()).isTrue();
	}

	@Test
	void aYesNeedsTheTickThatTheNoticeWasReadAndANoDoesNot() {
		assertThatThrownBy(() -> consentService.answer(meeting.getId(), member.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, TEXT, false, false)))
				.isInstanceOf(InvalidRequestException.class);
		assertThat(consentRepository.findByUserIdOrderByRecordedAtAsc(member.getId())).isEmpty();

		consentService.answer(meeting.getId(), member.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.DECLINED, TEXT, false, false));
		consentService.answer(meeting.getId(), member.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, TEXT, false, true));

		assertThat(consentRepository.findByUserIdOrderByRecordedAtAsc(member.getId()))
				.extracting(RecordingConsent::getKind, RecordingConsent::isNoticeRead)
				.containsExactly(tuple(RecordingConsentKind.DECLINED, false),
						tuple(RecordingConsentKind.ACCEPTED, true));
	}

	@Test
	void whileTheStepIsOffNobodyIsAskedAndNothingIsBlocked() {
		RecordingConsentService off = serviceWithText("");

		assertThat(off.meetingsToAskAbout(now)).isEmpty();
		assertThat(off.blockedMeetings(ROOM, now)).isEmpty();
		assertThat(off.lacksConsent(meeting.getId())).isFalse();
		assertThat(off.isWatching(now)).isFalse();
		assertThat(off.find(meeting.getId(), member.getId()).required()).isFalse();
		assertThatThrownBy(() -> off.answer(meeting.getId(), member.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, "", false, true)))
				.isInstanceOf(ConflictException.class);
	}

	/** Someone saves the meeting they opened before the withdrawal. */
	@Test
	void savingAnOlderCopyOfTheMeetingDoesNotUndoAWithdrawal() {
		runningWithItsBot();
		Meeting openedBefore = reloaded(meeting);
		entityManager.detach(openedBefore);
		say(member, RecordingConsentKind.WITHDRAWN);

		openedBefore.setNotes("Notlar");
		meetingRepository.saveAndFlush(openedBefore);

		assertThat(reloaded(meeting).getNotes()).isEqualTo("Notlar");
		assertThat(shareService.find(meeting.getId(), null, mentor.getId()).consentMissing()).isTrue();
	}

	/** As in a request of its own, where the mentor is not loaded with the meeting. */
	@Test
	void theMentorMayAnswerFirst() {
		entityManager.flush();
		entityManager.clear();

		RecordingConsentResponse after = consentService.answer(meeting.getId(), mentor.getId(),
				new AnswerRecordingConsentRequest(RecordingConsentKind.ACCEPTED, TEXT, false, true));

		assertThat(after.myAnswer()).isEqualTo(RecordingConsentKind.ACCEPTED);
		assertThat(after.people()).hasSize(3);
	}

	/** Its room or time would otherwise show what the bot heard there under another meeting. */
	@Test
	void aMeetingWithAWithdrawalStaysInItsRoomAndAtItsTime() {
		runningWithItsBot();
		say(member, RecordingConsentKind.WITHDRAWN);

		assertThatThrownBy(() -> meetingService.update(meeting.getId(), mentor.getId(),
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/new-room-abc", null)))
				.isInstanceOf(InvalidRequestException.class);
		assertThat(reloaded(meeting).getMeetLink()).isEqualTo(LINK);
		assertThatThrownBy(() -> MeetingService.requireRecordingNotHidden(reloaded(meeting)))
				.isInstanceOf(ConflictException.class);
	}

	/** Hidden only until everyone agrees, which holds the meeting in place just the same. */
	@Test
	void aMeetingSomeoneSaidNoToWhileItRanStaysAtItsTimeUntilEveryoneAgrees() {
		runningWithItsBot();
		AppUser joined = user("Yeni Üye", UserRole.MENTEE, team);
		entityManager.flush();
		say(joined, RecordingConsentKind.DECLINED);
		assertThat(consentService.isHidden(meeting.getId())).isTrue();
		assertThat(reloaded(meeting).getRecordingWithdrawnAt()).isNull();
		assertThatThrownBy(() -> MeetingService.requireRecordingNotHidden(reloaded(meeting)))
				.isInstanceOf(ConflictException.class);

		say(joined, RecordingConsentKind.ACCEPTED);
		assertThatCode(() -> MeetingService.requireRecordingNotHidden(reloaded(meeting))).doesNotThrowAnyException();
	}

	/** A copy made after the withdrawal carries no mark of its own. */
	@Test
	void aLaterCopyOfTheSessionDoesNotMoveItOutOfItsRoomEither() {
		runningWithItsBot();
		reloaded(meeting).setCreatedBy(entityManager.find(AppUser.class, mentor.getId()));
		say(member, RecordingConsentKind.WITHDRAWN);
		Meeting copy = meeting(entityManager.find(AppUser.class, mentor.getId()),
				entityManager.find(Organization.class, team.getId()), reloaded(meeting).getScheduledAt());
		copy.setCreatedBy(entityManager.find(AppUser.class, mentor.getId()));
		entityManager.flush();

		assertThatThrownBy(() -> meetingService.update(copy.getId(), mentor.getId(),
				new UpdateMeetingRequest(null, null, null, null, "https://meet.google.com/new-room-abc", null)))
				.isInstanceOf(InvalidRequestException.class);
	}

	/** Nobody can answer any more, so a mark set now would hide for good what everyone had agreed to. */
	@Test
	void aBotStillThereAfterTheMeetingIsTakenOutWithoutHidingTheNotes() {
		runningWithItsBot();
		user("Yeni Üye", UserRole.MENTEE, team);
		entityManager.flush();

		enforcer.recallBotsWithoutConsent(now.plus(3, ChronoUnit.HOURS));

		verify(provider).stopBot("google_meet", ROOM);
		assertThat(consentService.isHidden(meeting.getId())).isFalse();
	}

	/** Its bot left before the recall got through; the watchdog would keep closing the room's later bots for it. */
	@Test
	void aHiddenMeetingStillMarkedAsSentDoesNotEndALaterBotInItsRoom() {
		runningWithItsBot();
		say(member, RecordingConsentKind.WITHDRAWN);
		reloaded(meeting).setBotDispatchedAt(now.minus(12, ChronoUnit.MINUTES));
		botRuns();

		assertThat(watchdog.closeFinishedMeetings(now.plus(7, ChronoUnit.DAYS))).isZero();

		verify(provider, never()).stopBot(any(), any());
	}

	@Test
	void aWithdrawalHoldsAfterTheStepIsSwitchedOff() {
		runningWithItsBot();
		say(member, RecordingConsentKind.WITHDRAWN);

		RecordingConsentService off = serviceWithText("");
		assertThat(off.isHidden(meeting.getId())).isTrue();
		assertThat(off.blockedMeetings(ROOM, now)).containsExactly(meeting.getId());
		assertThat(off.isWatching(now)).isTrue();
	}

	@Test
	void theMentorSeesWhoAnsweredWhatAndTheTeamOnlyTheOutcome() {
		say(member, RecordingConsentKind.DECLINED);

		assertThat(consentService.find(meeting.getId(), mentor.getId()).people())
				.extracting(RecordingConsentResponse.Person::fullName, RecordingConsentResponse.Person::answer)
				.containsExactlyInAnyOrder(
						org.assertj.core.groups.Tuple.tuple("Mentor Bir", RecordingConsentKind.PENDING),
						org.assertj.core.groups.Tuple.tuple("Kurucu Bir", RecordingConsentKind.PENDING),
						org.assertj.core.groups.Tuple.tuple("Üye Bir", RecordingConsentKind.DECLINED));
		RecordingConsentResponse forTeam = consentService.find(meeting.getId(), founder.getId());
		assertThat(forTeam.people()).isEmpty();
		assertThat(forTeam.state()).isEqualTo(RecordingConsentState.REFUSED);
	}

	@Test
	void aMentorDoesNotReadTheNamesOfAnotherMentorsTeam() {
		AppUser otherMentor = user("Mentor İki", UserRole.MENTOR, null);
		Organization otherTeam = team("İkinci Takım");
		meeting(otherMentor, otherTeam, meeting.getScheduledAt());

		say(member, RecordingConsentKind.DECLINED);

		assertThat(consentService.find(meeting.getId(), otherMentor.getId()).people())
				.extracting(RecordingConsentResponse.Person::fullName)
				.containsExactly("Mentor İki");
		assertThat(bodiesOf(otherMentor)).singleElement().asString().startsWith("Bir katılımcı, ");
		assertThat(bodiesOf(mentor)).singleElement().asString().startsWith("Üye Bir, ");
	}

	@ParameterizedTest
	@EnumSource(UserRole.class)
	void someoneOutsideTheMeetingMayNeitherReadNorAnswer(UserRole role) {
		AppUser outsider = user("Yabancı Bir", role, role == UserRole.MENTEE ? team("Başka Takım") : null);

		assertThatThrownBy(() -> consentService.find(meeting.getId(), outsider.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> say(outsider, RecordingConsentKind.ACCEPTED))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	private void theBotIsKeptOutOnEveryPath() {
		assertThat(dispatch()).as("the planned send").isZero();
		assertThatThrownBy(() -> assistantService.addAdHocBot(mentor.getId(), new AddBotRequest(LINK)))
				.as("send the bot now")
				.isInstanceOfSatisfying(ConflictException.class,
						refused -> assertThat(refused.code()).isEqualTo(RecordingConsentService.CONSENT_MISSING));
		theAutomaticRetryIsRefused();
		verify(provider, never()).sendBot(any(), any(), any());
	}

	/** A bot that left before anyone spoke, which the watchdog would send again. */
	private void theAutomaticRetryIsRefused() {
		Meeting sent = reloaded(meeting);
		sent.setScheduledAt(now.plus(1, ChronoUnit.MINUTES));
		sent.setBotDispatchedAt(now.minus(4, ChronoUnit.MINUTES));
		entityManager.flush();
		when(provider.findLatestBot(any(), any())).thenReturn(new ProviderBotSummary(1L, "google_meet", ROOM,
				"completed", "left_alone", now.minus(4, ChronoUnit.MINUTES)));
		when(provider.getTranscript(any(), any())).thenReturn(new ProviderTranscriptResponse(List.of()));

		watchdog.closeFinishedMeetings(now);

		// After a withdrawal no bot may come again, so there the meeting is simply left alone.
		if (!consentService.isHidden(meeting.getId())) {
			assertThat(reloaded(meeting).getBotDispatchedAt()).as("handed back to the dispatcher").isNull();
		}
	}

	private void runningWithItsBot() {
		meeting.setScheduledAt(now.minus(10, ChronoUnit.MINUTES));
		everyoneAgrees();
		meeting.setBotDispatchedAt(now.minus(12, ChronoUnit.MINUTES));
		entityManager.flush();
		botRuns();
	}

	private void agreedBack(Instant start) {
		for (AppUser person : List.of(mentor, founder, member)) {
			consentRepository
					.save(RecordingConsent.of(meeting, person.getId(), RecordingConsentKind.ACCEPTED, false, true, TEXT,
							start));
		}
	}

	private int liveLines() {
		return assistantService.getTranscript(mentor.getId(), "google_meet", ROOM).segments().size();
	}

	private List<String> todosSeenBy(AppUser reader) {
		return noteService.findTodos(meeting.getId(), null, reader.getId()).stream().map(MeetingTodoResponse::title)
				.toList();
	}

	private void botRuns() {
		entityManager.flush();
		when(provider.getRunningBots()).thenReturn(
				new ProviderBotStatusResponse(List.of(new ProviderRunningBot("google_meet", ROOM, "active"))));
		when(provider.getTranscript(eq("google_meet"), eq(ROOM))).thenReturn(new ProviderTranscriptResponse(List.of(
				new ProviderTranscriptSegment("s1", "Üye Bir", "Gizli kalsın", 1.0))));
	}

	private void noBotRuns() {
		when(provider.getRunningBots()).thenReturn(new ProviderBotStatusResponse(List.of()));
	}

	private static List<TranscriptSegmentResponse> heard() {
		return List.of(new TranscriptSegmentResponse("s1", "Üye Bir", "Gizli kalsın", "00:00"));
	}

	private int dispatch() {
		entityManager.flush();
		int sent = dispatcher.dispatchDueMeetings(now);
		entityManager.clear();
		meeting = entityManager.find(Meeting.class, meeting.getId());
		return sent;
	}

	private void everyoneAgrees() {
		say(mentor, RecordingConsentKind.ACCEPTED);
		say(founder, RecordingConsentKind.ACCEPTED);
		say(member, RecordingConsentKind.ACCEPTED);
	}

	private RecordingConsentResponse say(AppUser person, RecordingConsentKind answer) {
		entityManager.flush();
		RecordingConsentResponse response = consentService.answer(meeting.getId(), person.getId(),
				new AnswerRecordingConsentRequest(answer, TEXT, false, true));
		meeting = entityManager.find(Meeting.class, meeting.getId());
		return response;
	}

	private Meeting reloaded(Meeting stale) {
		entityManager.flush();
		entityManager.clear();
		return entityManager.find(Meeting.class, stale.getId());
	}

	private RecordingConsentService serviceWithText(String text) {
		entityManager.flush();
		return new RecordingConsentService(consentRepository, meetingRepository,
				appUserRepository, accessService, notificationService, event -> {
				}, text, Clock.systemUTC());
	}

	@Autowired
	private com.dps.teknokent.repository.AppUserRepository appUserRepository;
	@Autowired
	private NotificationService notificationService;

	private List<String> notificationsOf(AppUser user) {
		return notifications(user).stream().map(Notification::getTitle).toList();
	}

	private List<String> bodiesOf(AppUser user) {
		return notifications(user).stream().map(Notification::getBody).toList();
	}

	private List<Notification> notifications(AppUser user) {
		return entityManager.createQuery("select n from Notification n where n.recipient.id = :id order by n.createdAt",
				Notification.class).setParameter("id", user.getId()).getResultList();
	}

	private Meeting meeting(AppUser with, Organization organization, Instant startsAt) {
		Meeting created = new Meeting();
		created.setMentor(with);
		created.setOrganization(organization);
		created.setScheduledAt(startsAt);
		created.setDurationMinutes(60);
		created.setMeetLink(LINK);
		created.setTranscribeRequested(true);
		created.setStatus(MeetingStatus.SCHEDULED);
		entityManager.persist(created);
		return created;
	}

	private Organization team(String name) {
		Organization organization = new Organization();
		organization.setName(name);
		entityManager.persist(organization);
		return organization;
	}

	private AppUser user(String name, UserRole role, Organization organization) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@example.com");
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		user.setOrganization(organization);
		entityManager.persist(user);
		return user;
	}
}
