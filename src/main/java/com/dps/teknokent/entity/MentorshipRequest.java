package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.dto.requests.CreateMentorshipRequestSubmission;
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
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "mentorship_request")
@Getter
@Setter
@NoArgsConstructor
public class MentorshipRequest {

	/** The mentor message of a request that a meeting planned on the calendar made or accepted. */
	public static final String FROM_CALENDAR = "Takvimden oluşturuldu";

	public static MentorshipRequest fromRequest(
			CreateMentorshipRequestSubmission request,
			AppUser requester,
			Organization organization,
			AppUser mentor) {
		MentorshipRequest mentorshipRequest = new MentorshipRequest();
		mentorshipRequest.requester = requester;
		mentorshipRequest.organization = organization;
		mentorshipRequest.mentor = mentor;
		mentorshipRequest.requestedForName = TextUtils.trim(request.requestedForName());
		mentorshipRequest.supportArea = TextUtils.trim(request.supportArea());
		mentorshipRequest.summary = TextUtils.trim(request.summary());
		mentorshipRequest.urgency = request.urgency();
		mentorshipRequest.mentorshipFormat = request.mentorshipFormat();
		mentorshipRequest.meetingMode = request.meetingMode();
		mentorshipRequest.status = MentorshipRequestStatus.PENDING;
		mentorshipRequest.requesterMessage = TextUtils.normalizeOptional(request.requesterMessage());
		mentorshipRequest.expectedOutcome = TextUtils.normalizeOptional(request.expectedOutcome());
		return mentorshipRequest;
	}

	public static MentorshipRequest forCalendarMeeting(
			AppUser requester,
			Organization organization,
			AppUser mentor,
			String agenda) {
		MentorshipRequest mentorshipRequest = new MentorshipRequest();
		mentorshipRequest.requester = requester;
		mentorshipRequest.organization = organization;
		mentorshipRequest.mentor = mentor;
		mentorshipRequest.requestedForName = requester.getFullName();
		String topic = TextUtils.normalizeOptional(agenda);
		mentorshipRequest.supportArea = topic == null ? "Takvim toplantısı" : topic;
		mentorshipRequest.summary = mentorshipRequest.supportArea;
		mentorshipRequest.urgency = MentorshipRequestUrgency.THIS_WEEK;
		mentorshipRequest.mentorshipFormat = MentorshipRequestFormat.SINGLE_MEETING;
		mentorshipRequest.meetingMode = MeetingMode.ONLINE;
		mentorshipRequest.status = MentorshipRequestStatus.ACCEPTED;
		mentorshipRequest.mentorMessage = FROM_CALENDAR;
		return mentorshipRequest;
	}

	/**
	 * Whether {@link #forCalendarMeeting} made this, so its support area is the meeting's agenda. A startup's own
	 * waiting
	 * request that a calendar meeting accepted has the same message, but a summary of its own.
	 */
	public boolean isMadeForCalendarMeeting() {
		return FROM_CALENDAR.equals(mentorMessage) && Objects.equals(summary, supportArea);
	}

	public void recordDecision(MentorshipRequestStatus decision, String message) {
		status = decision;
		if (decision == MentorshipRequestStatus.DECLINED) {
			rejectionReason = TextUtils.trim(message);
		} else {
			mentorMessage = TextUtils.trim(message);
		}
	}

	/**
	 * Whether the mentor and the requester can still write to each other here: while the request is open, and for good
	 * once the two worked together. One that was only ever refused or withdrawn is read-only, and so is one whose
	 * other side's account was deleted.
	 */
	public boolean takesMessages() {
		boolean bothHere = mentor.getStatus() != UserAccountStatus.DELETED
				&& requester.getStatus() != UserAccountStatus.DELETED;
		return bothHere && isOpenOrWorkedTogether();
	}

	/** False for one that was only ever refused or withdrawn: the mentee has to ask again before anything goes on. */
	public boolean isOpenOrWorkedTogether() {
		return status.isOpen() || status == MentorshipRequestStatus.ACCEPTED || acceptedAt != null;
	}

	/** Whether the requester is still on the startup they asked for; a meeting for it would no longer be theirs. */
	public boolean isRequesterOnTeam() {
		return requester.getOrganization() != null
				&& requester.getOrganization().getId().equals(organization.getId());
	}

	/** The mentor or the requester: the two people the chat is between. */
	public boolean isBetween(AppUser user) {
		return user.getId().equals(mentor.getId()) || user.getId().equals(requester.getId());
	}

	public void markReplied() {
		status = MentorshipRequestStatus.PENDING;
	}

	public void withdraw() {
		status = MentorshipRequestStatus.WITHDRAWN;
	}

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "requester_id", nullable = false)
	private AppUser requester;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "organization_id", nullable = false)
	private Organization organization;

	/** The mentee's program when this began; null for a startup outside any program. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "program_id")
	private Program program;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "mentor_id", nullable = false)
	private AppUser mentor;

	@Column(name = "requested_for_name", nullable = false, columnDefinition = "TEXT")
	private String requestedForName;

	@Column(name = "support_area", nullable = false, columnDefinition = "TEXT")
	private String supportArea;

	@Column(nullable = false, columnDefinition = "TEXT")
	private String summary;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private MentorshipRequestUrgency urgency;

	@Enumerated(EnumType.STRING)
	@Column(name = "mentorship_format", nullable = false)
	private MentorshipRequestFormat mentorshipFormat;

	@Enumerated(EnumType.STRING)
	@Column(name = "meeting_mode", nullable = false)
	private MeetingMode meetingMode;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private MentorshipRequestStatus status;

	/** When the mentorship began: the first time the request was accepted, kept if it later changes. */
	@Column(name = "accepted_at")
	private Instant acceptedAt;

	@Column(name = "requester_message", columnDefinition = "TEXT")
	private String requesterMessage;

	@Column(name = "expected_outcome", columnDefinition = "TEXT")
	private String expectedOutcome;

	@Column(name = "mentor_message", columnDefinition = "TEXT")
	private String mentorMessage;

	@Column(name = "rejection_reason", columnDefinition = "TEXT")
	private String rejectionReason;

	@Column(name = "planned_session_count")
	private Integer plannedSessionCount;

	public void planSessions(Integer plannedSessionCount) {
		this.plannedSessionCount = plannedSessionCount;
	}

	// Written only by the repository's bulk updates, so reading or writing a message leaves updatedAt alone: on a
	// closed request it is the day it was closed, which the chat shows.
	@Column(name = "mentor_read_at", updatable = false)
	private Instant mentorReadAt;

	@Column(name = "mentee_read_at", updatable = false)
	private Instant menteeReadAt;

	// Written only by RequestFollowUpService's bulk updates: a request being saved at the same moment must not put an
	// older value back, or the same person would be told again.
	/** When the mentor was reminded that this request waits for an answer. */
	@Column(name = "answer_reminded_at", updatable = false)
	private Instant answerRemindedAt;

	/** When the program's coordinators were told that it is still unanswered. */
	@Column(name = "coordinator_alerted_at", updatable = false)
	private Instant coordinatorAlertedAt;

	/** The last time the mentor was mailed about messages they had not read here. */
	@Column(name = "mentor_mailed_at", updatable = false)
	private Instant mentorMailedAt;

	/** The last time the requester was mailed about the mentor's messages they had not read here. */
	@Column(name = "mentee_mailed_at", updatable = false)
	private Instant menteeMailedAt;

	/** Sets the read time on this copy only; {@code MentorshipRequestRepository} saves it. */
	public void markReadBy(AppUser reader, Instant at) {
		if (reader.getId().equals(mentor.getId())) {
			mentorReadAt = at;
		} else {
			menteeReadAt = at;
		}
	}

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	/**
	 * A request reaches ACCEPTED along several paths (the mentor's answer, the mentee taking a proposed time, a
	 * meeting made from the calendar, a coordinator's match), so the start is stamped on save rather than in each one.
	 * A bulk JPQL or native UPDATE skips this, so one that accepts requests must set accepted_at itself.
	 */
	@PrePersist
	@PreUpdate
	void stampAcceptance() {
		if (status == MentorshipRequestStatus.ACCEPTED && acceptedAt == null) {
			acceptedAt = Instant.now();
		}
	}
}
