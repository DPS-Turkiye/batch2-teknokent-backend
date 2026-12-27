package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import com.dps.teknokent.domain.RecordingConsentKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One step in a person's consent to the meeting assistant, kept as proof: who, for which meeting and start, to which
 * text version, and when. Rows are never changed; the newest one is the person's answer.
 */
@Entity
@Table(name = "recording_consent")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecordingConsent {

	@Id
	private UUID id;

	@Column(name = "meeting_id", nullable = false, updatable = false)
	private UUID meetingId;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 16, updatable = false)
	private RecordingConsentKind kind;

	/** The person said that someone without an account will be in the meeting. */
	@Column(name = "guests_expected", nullable = false, updatable = false)
	private boolean guestsExpected;

	/** The person ticked that they had read the privacy notice, which has the same version as the text. */
	@Column(name = "notice_read", nullable = false, updatable = false)
	private boolean noticeRead;

	@Column(name = "text_version", nullable = false, length = 64, updatable = false)
	private String textVersion;

	/** The start they were asked about: a meeting moved to another time is asked about again. */
	@Column(name = "meeting_starts_at", nullable = false, updatable = false)
	private Instant meetingStartsAt;

	@Column(name = "recorded_at", nullable = false, updatable = false)
	private Instant recordedAt;

	public static RecordingConsent of(Meeting meeting, UUID userId, RecordingConsentKind kind, boolean guestsExpected,
			boolean noticeRead, String textVersion, Instant recordedAt) {
		RecordingConsent consent = new RecordingConsent();
		consent.id = UUID.randomUUID();
		consent.meetingId = meeting.getId();
		consent.userId = userId;
		consent.kind = kind;
		consent.guestsExpected = guestsExpected;
		consent.noticeRead = noticeRead;
		consent.textVersion = textVersion;
		consent.meetingStartsAt = meeting.getScheduledAt();
		consent.recordedAt = recordedAt;
		return consent;
	}
}
