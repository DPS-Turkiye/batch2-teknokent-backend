package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MeetingStatus;
import com.dps.teknokent.dto.requests.CreateMeetingRequest;
import com.dps.teknokent.util.TextUtils;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "meeting")
@Getter
@Setter
@NoArgsConstructor
public class Meeting {

	public static Meeting fromRequest(CreateMeetingRequest request, Organization organization, AppUser mentor) {
		Meeting meeting = new Meeting();
		meeting.organization = organization;
		meeting.mentor = mentor;
		meeting.scheduledAt = request.scheduledAt();
		meeting.durationMinutes = request.durationMinutes();
		meeting.agenda = TextUtils.normalizeOptional(request.agenda());
		meeting.notes = TextUtils.normalizeOptional(request.notes());
		meeting.outcomes = TextUtils.normalizeOptional(request.outcomes());
		meeting.meetLink = TextUtils.normalizeOptional(request.meetLink());
		meeting.transcribeRequested = Boolean.TRUE.equals(request.transcribeRequested());
		meeting.status = request.status();
		return meeting;
	}

	/**
	 * A copy moved to another time leaves its creator's session: at the new time it would otherwise join whatever
	 * else that creator holds then. The creator's own meeting stays theirs.
	 */
	public void leaveSessionIfMoved(Instant newStart) {
		boolean moved = scheduledAt != null && !scheduledAt.equals(newStart);
		boolean ownMeeting = createdBy != null && mentor != null && createdBy.getId().equals(mentor.getId());
		if (moved && !ownMeeting) {
			createdBy = null;
		}
	}

	public boolean isInPerson() {
		return mentorshipRequest != null && mentorshipRequest.getMeetingMode() == MeetingMode.IN_PERSON;
	}

	/** Cancelled, or the team did not come: never counted as a meeting that was held. */
	public boolean didNotTakePlace() {
		return status == MeetingStatus.CANCELLED || noShowAt != null;
	}

	public void markNoShow(Instant at, String note) {
		noShowAt = at;
		noShowNote = TextUtils.normalizeOptional(note);
		heldConfirmedAt = null;
	}

	public void clearNoShow() {
		noShowAt = null;
		noShowNote = null;
	}

	public Meeting copyFor(Organization guestOrganization, AppUser guestMentor) {
		Meeting copy = new Meeting();
		copy.organization = guestOrganization;
		copy.mentor = guestMentor;
		copy.createdBy = createdBy;
		copy.scheduledAt = scheduledAt;
		copy.durationMinutes = durationMinutes;
		copy.agenda = agenda;
		copy.notes = notes;
		copy.outcomes = outcomes;
		copy.meetLink = meetLink;
		copy.transcribeRequested = transcribeRequested;
		copy.botDispatchedAt = botDispatchedAt;
		copy.status = status;
		return copy;
	}

	public static Meeting forLoggedEntry(
			MentorshipRequest request,
			Instant scheduledAt,
			Integer durationMinutes,
			String agenda,
			String notes,
			String outcomes,
			MeetingStatus status,
			String meetLink,
			boolean transcribeRequested) {
		Meeting meeting = new Meeting();
		meeting.mentorshipRequest = request;
		meeting.organization = request.getOrganization();
		meeting.mentor = request.getMentor();
		meeting.scheduledAt = scheduledAt;
		meeting.durationMinutes = durationMinutes;
		meeting.agenda = TextUtils.normalizeOptional(agenda);
		meeting.notes = TextUtils.normalizeOptional(notes);
		meeting.outcomes = TextUtils.normalizeOptional(outcomes);
		meeting.meetLink = TextUtils.normalizeOptional(meetLink);
		meeting.status = status;
		meeting.transcribeRequested = transcribeRequested;
		return meeting;
	}

	public static Meeting forMentorshipRequest(MentorshipRequest request, MentorAvailabilitySlot slot) {
		Meeting meeting = new Meeting();
		meeting.mentorshipRequest = request;
		meeting.organization = request.getOrganization();
		meeting.mentor = request.getMentor();
		meeting.scheduledAt = slot.getStartsAt();
		meeting.durationMinutes = slot.getDurationMinutes();
		meeting.agenda = request.getSupportArea() + " — Mentorluk Görüşmesi";
		meeting.status = MeetingStatus.SCHEDULED;
		return meeting;
	}

	/**
	 * A startup's booking of one of the mentor's open times: confirmed at once, with no mentorship request behind
	 * it. The topic is its agenda.
	 */
	public static Meeting forInstantBooking(Organization organization, AppUser mentor, MentorAvailabilitySlot slot,
			String topic, String note) {
		Meeting meeting = new Meeting();
		meeting.organization = organization;
		meeting.mentor = mentor;
		meeting.scheduledAt = slot.getStartsAt();
		meeting.durationMinutes = slot.getDurationMinutes();
		// Both go into the mentor's bell and mail.
		meeting.agenda = TextUtils.oneLine(topic);
		meeting.bookingNote = TextUtils.oneLine(note);
		meeting.instantBooking = true;
		meeting.status = MeetingStatus.SCHEDULED;
		return meeting;
	}

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "organization_id", nullable = false)
	private Organization organization;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mentor_id")
	private AppUser mentor;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mentorship_request_id")
	private MentorshipRequest mentorshipRequest;

	/**
	 * The mentor who planned the session; every copy of it, on whichever mentor's calendar, names the same one. Null
	 * on a meeting booked another way and on those made before the column.
	 */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "created_by_id")
	private AppUser createdBy;

	@Column(name = "scheduled_at", nullable = false)
	private Instant scheduledAt;

	@Column(name = "duration_minutes", nullable = false)
	private Integer durationMinutes;

	@Column(columnDefinition = "TEXT")
	private String agenda;

	@Column(columnDefinition = "TEXT")
	private String notes;

	@Column(columnDefinition = "TEXT")
	private String outcomes;

	@Column(name = "meet_link", length = 2048)
	private String meetLink;

	@Column(name = "transcribe_requested", nullable = false)
	private boolean transcribeRequested;

	@Column(name = "bot_dispatched_at")
	private Instant botDispatchedAt;

	/**
	 * Someone withdrew their consent once the meeting had begun: nothing recorded of it is shown or stored. Written
	 * only by {@code MeetingRepository.markRecordingWithdrawn}, so saving a meeting read earlier cannot undo it.
	 */
	@Column(name = "recording_withdrawn_at", updatable = false)
	@Setter(AccessLevel.NONE)
	private Instant recordingWithdrawnAt;

	/** The meeting was on while not everyone agreed. Hidden like a withdrawal, but only until everyone agrees. */
	@Column(name = "recording_blocked_at", updatable = false)
	@Setter(AccessLevel.NONE)
	private Instant recordingBlockedAt;

	@Column(name = "reminder_sent_at")
	private Instant reminderSentAt;

	@Column(name = "day_reminder_sent_at")
	private Instant dayReminderSentAt;

	@Column(name = "held_confirmed_at")
	private Instant heldConfirmedAt;

	/** Set when the mentor marks that the team did not come; the meeting then counts nowhere, like a cancelled one. */
	@Column(name = "no_show_at")
	private Instant noShowAt;

	@Column(name = "no_show_note")
	private String noShowNote;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private MeetingStatus status;

	/** Set with the other cancel fields when someone cancels the meeting before it starts; the row is kept. */
	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "cancelled_by_id")
	private AppUser cancelledBy;

	@Enumerated(EnumType.STRING)
	@Column(name = "cancel_category", length = 32)
	private MeetingCancelCategory cancelCategory;

	@Column(name = "cancel_note", length = 500)
	private String cancelNote;

	/** Cancelled less than 24 hours before the start; recorded, with no other consequence. */
	@Column(name = "cancelled_late", nullable = false)
	private boolean cancelledLate;

	/** A startup booked one of the mentor's open times outright, with no request (see InstantBookingService). */
	@Column(name = "instant_booking", nullable = false)
	private boolean instantBooking;

	/** What the startup wrote when booking it; only on an instant booking. */
	@Column(name = "booking_note", length = 500)
	private String bookingNote;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
