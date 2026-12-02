package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.dto.requests.MeetingRecipient;
import com.dps.teknokent.dto.requests.PreviewMeetingRequest;
import com.dps.teknokent.dto.responses.MeetingPreviewResponse;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MeetingRepository;

@ExtendWith(MockitoExtension.class)
class MeetingPreviewServiceTest {

	private static final Instant START = Instant.parse("2026-11-30T17:00:00Z");

	@Mock
	private MentorMeetingTargets mentorMeetingTargets;
	@Mock
	private MeetingRepository meetingRepository;
	@Mock
	private AppUserRepository appUserRepository;

	private MeetingPreviewService service;
	private final AppUser caller = mentor("Leyla");
	private final AppUser kemal = mentor("Kemal");
	private final AppUser ayse = mentor("Ayşe");
	private final UUID program = UUID.randomUUID();
	private final UUID team = UUID.randomUUID();
	private final UUID otherTeam = UUID.randomUUID();

	@BeforeEach
	void setUp() {
		service = new MeetingPreviewService(mentorMeetingTargets, meetingRepository, appUserRepository);
		for (UUID id : List.of(team, otherTeam)) {
			lenient().when(mentorMeetingTargets.resolve(caller.getId(), null, program, id))
					.thenReturn(new MentorMeetingTargets.Target(id, Set.of(kemal.getId(), ayse.getId())));
		}
		lenient().when(appUserRepository.findAllById(any())).thenReturn(List.of(kemal, ayse));
	}

	@Test
	void countsEachTeamAndMentorOnce() {
		MeetingPreviewResponse preview = preview(recipient(team), recipient(otherTeam), recipient(team));

		assertThat(preview.teamCount()).isEqualTo(2);
		assertThat(preview.otherMentors()).extracting(MeetingPreviewResponse.Mentor::fullName)
				.containsExactly("Ayşe", "Kemal");
		assertThat(preview.callerBusy()).isFalse();
	}

	@Test
	void marksTheMentorsWhoseMeetingOverlapsTheSession() {
		booked(meeting(kemal, START.minusSeconds(1800), 60, null), meeting(caller, START.plusSeconds(1800), 30, null));

		MeetingPreviewResponse preview = preview(recipient(team));

		assertThat(preview.callerBusy()).isTrue();
		assertThat(preview.otherMentors()).filteredOn(MeetingPreviewResponse.Mentor::busy)
				.extracting(MeetingPreviewResponse.Mentor::id).containsExactly(kemal.getId());
	}

	@Test
	void aMeetingThatEndsAsTheSessionStartsOrStartsAsItEndsIsNoClash() {
		booked(meeting(kemal, START.minusSeconds(3600), 60, null), meeting(ayse, START.plusSeconds(3600), 60, null));

		assertThat(preview(recipient(team)).otherMentors()).noneMatch(MeetingPreviewResponse.Mentor::busy);
	}

	@Test
	void theSessionTheCallerPlannedAtThatStartIsNoClashButAnotherMentorsMeetingIs() {
		booked(meeting(caller, START, 60, caller), meeting(kemal, START, 60, caller), meeting(ayse, START, 60, null));

		MeetingPreviewResponse preview = preview(recipient(team));

		assertThat(preview.callerBusy()).isFalse();
		assertThat(preview.otherMentors()).filteredOn(MeetingPreviewResponse.Mentor::busy)
				.extracting(MeetingPreviewResponse.Mentor::id).containsExactly(ayse.getId());
	}

	@Test
	void tellsNothingAboutAProgramTheCallerMayNotPlanIn() {
		when(mentorMeetingTargets.resolve(caller.getId(), null, program, team))
				.thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));

		assertThatThrownBy(() -> preview(recipient(team))).isInstanceOf(ResponseStatusException.class);
		verifyNoInteractions(meetingRepository, appUserRepository);
	}

	private MeetingPreviewResponse preview(MeetingRecipient... recipients) {
		return service.preview(caller.getId(), new PreviewMeetingRequest(START, 60, List.of(recipients)));
	}

	private MeetingRecipient recipient(UUID organizationId) {
		return new MeetingRecipient(null, program, organizationId);
	}

	private void booked(Meeting... meetings) {
		when(meetingRepository.findByMentorIdInAndStatusAndScheduledAtBetween(any(), any(), any(), any()))
				.thenReturn(List.of(meetings));
	}

	private static AppUser mentor(String name) {
		AppUser user = new AppUser();
		user.setId(UUID.randomUUID());
		user.setFullName(name);
		return user;
	}

	private static Meeting meeting(AppUser mentor, Instant at, int minutes, @Nullable AppUser createdBy) {
		Meeting meeting = new Meeting();
		meeting.setMentor(mentor);
		meeting.setCreatedBy(createdBy);
		meeting.setScheduledAt(at);
		meeting.setDurationMinutes(minutes);
		return meeting;
	}
}
