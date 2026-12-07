package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.ActionItemStatus;
import com.dps.teknokent.domain.StartupStage;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.ActionItem;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.ProgramAssignment;

public record ProcessAssignmentResponse(
		UUID id,
		@Nullable UUID roundId,
		StartupStage stage,
		String title,
		String description,
		ActionItemStatus status,
		LocalDate dueDate,
		UUID submissionDocumentId,
		@Nullable String submissionFilename,
		@Nullable String createdByName,
		@Nullable UserRole createdByRole,
		Instant createdAt,
		@Nullable UUID phaseId,
		@Nullable UUID programAssignmentId,
		boolean fileRequired,
		boolean replaceable,
		@Nullable Integer gradeScore,
		@Nullable String gradeNote,
		@Nullable String gradedByName,
		@Nullable Instant gradedAt) {

	/**
	 * {@code phaseId}: the program phase the Ödev belongs to, or null ("Fazsız görevler").
	 * {@code programAssignmentId}: the program Ödev this copy came from ("Ödev ver"), or null.
	 * {@code fileRequired}: whether it is handed in only with a file; every Ödev but a program one that asks for no
	 * file is.
	 * {@code replaceable}: whether its handed-in file may still be swapped (until the end of the due day).
	 * {@code showGrade}: whether the reader may see the coordinator's grade (the team and program staff, not mentors);
	 * without it the grade fields are null.
	 */
	public static ProcessAssignmentResponse fromEntity(ActionItem item, @Nullable String submissionFilename,
			@Nullable UUID phaseId, boolean replaceable, boolean showGrade) {
		AppUser creator = item.getCreatedBy();
		ProgramAssignment program = item.getProgramAssignment();
		AppUser grader = item.getGradedBy();
		return new ProcessAssignmentResponse(item.getId(), item.getRound() == null ? null : item.getRound().getId(),
				item.getStage(), item.getTitle(), item.getDescription(), item.getStatus(), item.getDueDate(),
				item.getSubmissionDocumentId(), submissionFilename, creator == null ? null : creator.getFullName(),
				creator == null ? null : creator.getRole(), item.getCreatedAt(), phaseId,
				program == null ? null : program.getId(), program == null || program.isFileRequired(), replaceable,
				showGrade ? item.getGradeScore() : null, showGrade ? item.getGradeNote() : null,
				showGrade && grader != null ? grader.getFullName() : null, showGrade ? item.getGradedAt() : null);
	}
}
