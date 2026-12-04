package com.dps.teknokent.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A mentor's weekly availability check: whether they updated their times this week and which mails went out. */
@Entity
@Table(name = "mentor_availability_week", uniqueConstraints = @UniqueConstraint(name = "uq_mentor_availability_week", columnNames = {
		"mentor_id", "week_start" }))
@Getter
@Setter
@NoArgsConstructor
public class MentorAvailabilityWeek {

	public static MentorAvailabilityWeek create(UUID mentorId, LocalDate weekStart) {
		MentorAvailabilityWeek week = new MentorAvailabilityWeek();
		week.mentorId = mentorId;
		week.weekStart = weekStart;
		return week;
	}

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "mentor_id", nullable = false)
	private UUID mentorId;

	/** The week's Monday in Europe/Istanbul. */
	@Column(name = "week_start", nullable = false)
	private LocalDate weekStart;

	/** The last change to the mentor's times, or "my times are still right", in this week. */
	@Column(name = "confirmed_at")
	private Instant confirmedAt;

	@Column(name = "dismissed_at")
	private Instant dismissedAt;

	@Column(name = "first_mailed_at")
	private Instant firstMailedAt;

	@Column(name = "second_mailed_at")
	private Instant secondMailedAt;
}
