package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** That a team's two overlapping sessions, one in each of two programs, were told to the people concerned. */
@Entity
@Table(name = "program_clash_notice", uniqueConstraints = @UniqueConstraint(name = "uq_program_clash_notice", columnNames = {
		"organization_id", "first_program_id", "first_starts_at", "first_ends_at", "second_program_id",
		"second_starts_at", "second_ends_at" }))
@Getter
@Setter
@NoArgsConstructor
public class ProgramClashNotice {

	@Id
	private UUID id;

	@Column(name = "organization_id", nullable = false)
	private UUID organizationId;

	@Column(name = "first_program_id", nullable = false)
	private UUID firstProgramId;

	@Column(name = "first_starts_at", nullable = false)
	private Instant firstStartsAt;

	@Column(name = "first_ends_at", nullable = false)
	private Instant firstEndsAt;

	@Column(name = "second_program_id", nullable = false)
	private UUID secondProgramId;

	@Column(name = "second_starts_at", nullable = false)
	private Instant secondStartsAt;

	@Column(name = "second_ends_at", nullable = false)
	private Instant secondEndsAt;

	/** False while one of the sessions is in a week the coordinator hides from the team. */
	@Column(name = "team_notified", nullable = false)
	private boolean teamNotified;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;
}
