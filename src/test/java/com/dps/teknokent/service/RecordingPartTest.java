package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.repository.MeetingRepository;

class RecordingPartTest {

	private static final String ROOM = "aaa-bbbb-ccc";
	private static final Instant START = Instant.parse("2026-12-09T07:00:00Z");
	private static final Instant NOW = START.plus(Duration.ofHours(3));

	private final MeetingRepository meetingRepository = mock(MeetingRepository.class);
	private final Organization mentoredTeam = team();

	@Test
	void aMeetingAloneInItsRoomKeepsEverythingEvenWhatWasSaidEarlyOrHasNoTime() {
		RecordingPart part = part(meeting(START), meeting(START.plus(Duration.ofDays(7))));

		assertThat(part.covers(at(Duration.ofMinutes(-10)))).isTrue();
		assertThat(part.covers(at(Duration.ofMinutes(100)))).isTrue();
		assertThat(part.covers(12.5)).isTrue();
		assertThat(part.covers(null)).isTrue();
	}

	@Test
	void theNextMeetingsStartEndsThePart() {
		RecordingPart part = part(meeting(START), meeting(START.plus(Duration.ofHours(1))),
				meeting(START.plus(Duration.ofHours(2))));

		assertThat(part.covers(at(Duration.ofMinutes(59)))).isTrue();
		assertThat(part.covers(at(Duration.ofMinutes(60)))).isFalse();
	}

	@Test
	void afterAnotherMeetingThePartBeginsAtItsOwnStart() {
		RecordingPart part = part(meeting(START.minus(Duration.ofHours(1))), meeting(START));

		assertThat(part.covers(at(Duration.ofSeconds(-1)))).isFalse();
		assertThat(part.covers(at(Duration.ZERO))).isTrue();
	}

	@Test
	void wordsWithoutAUsableTimeAreLeftOutOfASharedRecording() {
		RecordingPart part = part(meeting(START), meeting(START.plus(Duration.ofHours(1))));

		assertThat(part.covers(12.5)).isFalse();
		assertThat(part.covers(null)).isFalse();
	}

	@Test
	void anOlderRecordingInTheRoomIsNeverPartOfThisMeeting() {
		RecordingPart part = part(meeting(START.minus(Duration.ofDays(7))), meeting(START));

		assertThat(part.covers(at(Duration.ofDays(-7)))).isFalse();
		assertThat(part.covers(at(Duration.ofHours(-4)))).isFalse();
		assertThat(part.covers(at(Duration.ofMinutes(-10)))).isTrue();
	}

	@Test
	void aMeetingThatDidNotTakePlaceCopiesOfTheSessionAndOtherRoomsCutNothing() {
		Meeting cancelled = meeting(START.plus(Duration.ofMinutes(30)));
		cancelled.setStatus(MeetingStatus.CANCELLED);
		Meeting noShow = meeting(START.plus(Duration.ofMinutes(30)));
		noShow.markNoShow(NOW, null);
		Meeting otherRoom = meeting(START.plus(Duration.ofMinutes(30)));
		otherRoom.setMeetLink("https://meet.google.com/ddd-eeee-fff");

		RecordingPart part = part(meeting(START), meeting(START), cancelled, noShow, otherRoom);

		assertThat(part.shared()).isFalse();
		assertThat(part.covers(at(Duration.ofMinutes(45)))).isTrue();
	}

	@Test
	void anotherTeamsOwnMeetingPlacedDuringAMentorsMeetingCutsOnlyAtItsPlannedEnd() {
		RecordingPart part = part(mentored(), ownMeeting(team(), Duration.ofMinutes(30)));

		assertThat(part.covers(at(Duration.ofMinutes(59)))).isTrue();
		assertThat(part.covers(at(Duration.ofMinutes(60)))).isFalse();
	}

	@Test
	void anotherTeamsOwnMeetingBeforeOrAfterAMentorsMeetingKeepsItsWords() {
		RecordingPart part = part(ownMeeting(team(), Duration.ofHours(-1)), mentored(),
				ownMeeting(team(), Duration.ofHours(1)));

		assertThat(part.covers(at(Duration.ofMinutes(-1)))).isFalse();
		assertThat(part.covers(at(Duration.ofMinutes(59)))).isTrue();
		assertThat(part.covers(at(Duration.ofMinutes(60)))).isFalse();
	}

	@Test
	void theSameTeamsOwnMeetingStillCuts() {
		RecordingPart part = part(mentored(), ownMeeting(mentoredTeam, Duration.ofMinutes(30)));

		assertThat(part.covers(at(Duration.ofMinutes(45)))).isFalse();
	}

	private Meeting mentored() {
		Meeting mentored = ownMeeting(mentoredTeam, Duration.ZERO);
		mentored.setMentor(new AppUser());
		return mentored;
	}

	private static Meeting ownMeeting(Organization team, Duration afterStart) {
		Meeting meeting = meeting(START.plus(afterStart));
		meeting.setOrganization(team);
		meeting.setDurationMinutes(60);
		return meeting;
	}

	private static Organization team() {
		Organization team = new Organization();
		team.setId(UUID.randomUUID());
		return team;
	}

	private RecordingPart part(Meeting... inTheRoom) {
		when(meetingRepository.findByMeetLinkContainingIgnoreCase(ROOM)).thenReturn(List.of(inTheRoom));
		return RecordingPart.of(START, ROOM, meetingRepository, NOW);
	}

	private static Meeting meeting(Instant start) {
		Meeting meeting = new Meeting();
		meeting.setMeetLink("https://meet.google.com/" + ROOM);
		meeting.setStatus(MeetingStatus.COMPLETED);
		meeting.setScheduledAt(start);
		return meeting;
	}

	private static double at(Duration afterStart) {
		return START.plus(afterStart).getEpochSecond();
	}
}
