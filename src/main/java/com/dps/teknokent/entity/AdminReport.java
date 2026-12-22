package com.dps.teknokent.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** An official program report an admin created on Raporlama; its two files are in S3. */
@Entity
@Table(name = "admin_report")
@Getter
@Setter
@NoArgsConstructor
public class AdminReport {

	@Id
	private UUID id;

	@Column(name = "program_names", nullable = false, columnDefinition = "TEXT")
	private String programNames;

	@Column(name = "period_from", nullable = false)
	private LocalDate periodFrom;

	@Column(name = "period_to", nullable = false)
	private LocalDate periodTo;

	@Column(columnDefinition = "TEXT")
	private String note;

	@Column(name = "include_scores", nullable = false)
	private boolean includeScores;

	@Column(name = "include_comments", nullable = false)
	private boolean includeComments;

	@Column(name = "pdf_key", nullable = false, columnDefinition = "TEXT")
	private String pdfKey;

	@Column(name = "xlsx_key", nullable = false, columnDefinition = "TEXT")
	private String xlsxKey;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "created_by")
	private AppUser createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;
}
