package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A file a coordinator added to one week of a program's plan (Eğitim materyalleri). It hangs on the week's number,
 * not its row, because saving the plan re-creates the week rows.
 */
@Entity
@Table(name = "program_week_material")
@Getter
@Setter
@NoArgsConstructor
public class ProgramWeekMaterial {

	@Id
	private UUID id;

	@Column(name = "program_id", nullable = false)
	private UUID programId;

	@Column(name = "week_number", nullable = false)
	private int weekNumber;

	@Column(name = "document_id", nullable = false, unique = true)
	private UUID documentId;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;
}
