package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import com.dps.teknokent.domain.TimeRanges;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** What a mentor's program already knows about their mentoring hours, and whether a change waits to be announced. */
@Entity
@Table(name = "mentor_hours_announcement")
@Getter
@Setter
@NoArgsConstructor
public class MentorHoursAnnouncement {

	public static MentorHoursAnnouncement create(UUID mentorId) {
		MentorHoursAnnouncement announcement = new MentorHoursAnnouncement();
		announcement.mentorId = mentorId;
		return announcement;
	}

	@Id
	@Column(name = "mentor_id")
	private UUID mentorId;

	/** Future times that are not news: announced before, or already open when the waiting changes began. */
	@Column(name = "known_times", nullable = false, columnDefinition = "TEXT")
	private String knownTimes = "";

	/** The mentor's last change that is not settled yet; null when nothing waits. */
	@Column(name = "changed_at")
	private Instant changedAt;

	@Column(name = "mailed_at")
	private Instant mailedAt;

	public TimeRanges known() {
		return TimeRanges.parse(knownTimes);
	}

	public void know(TimeRanges times) {
		knownTimes = times.format();
	}
}
