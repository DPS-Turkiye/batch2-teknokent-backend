package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import com.dps.teknokent.entity.ProgramWeekMaterial;
import com.dps.teknokent.entity.StoredDocument;

/** One file of a week's Eğitim materyalleri; the file itself is read through its own content path. */
public record ProgramWeekMaterialResponse(
		UUID id,
		int week,
		String filename,
		String contentType,
		long sizeBytes,
		Instant createdAt) {

	public static ProgramWeekMaterialResponse of(ProgramWeekMaterial material, StoredDocument file) {
		return new ProgramWeekMaterialResponse(material.getId(), material.getWeekNumber(),
				file.getOriginalFilename(), file.getContentType(), file.getSizeBytes(), material.getCreatedAt());
	}
}
