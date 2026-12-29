package com.dps.teknokent.service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.dto.responses.ProgramWeekMaterialResponse;
import com.dps.teknokent.dto.responses.StoredDocumentResponse;
import com.dps.teknokent.entity.ProgramWeekMaterial;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.ProgramWeekMaterialRepository;
import com.dps.teknokent.repository.ProgramWeekRepository;
import com.dps.teknokent.repository.StoredDocumentRepository;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Müfredat › Haftalık plan › Eğitim materyalleri: files a program's coordinators add to one saved week. The
 * coordinators add and remove them; they and admins read every week's. The program's participants (its mentees and
 * accepted mentors) read the files of exactly the weeks they may see (ProgramWeekService); anyone else is refused.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProgramWeekMaterialService {

	static final int MAX_PER_WEEK = 20;

	private final CoordinatorProgramService coordinatorProgramService;
	private final ProgramWeekService programWeekService;
	private final ProgramWeekRepository programWeekRepository;
	private final ProgramWeekMaterialRepository materialRepository;
	private final StoredDocumentRepository storedDocumentRepository;
	private final DocumentService documentService;
	private final ObjectStorage objectStorage;

	/** One file, as a download endpoint streams it. */
	@SuppressWarnings("ArrayRecordComponent") // Carries a file's bytes to the controller; never compared or hashed.
	public record MaterialContent(String filename, String contentType, byte[] bytes) {
	}

	@Transactional(readOnly = true)
	public List<ProgramWeekMaterialResponse> ofProgram(UUID actorId, UUID programId) {
		coordinatorProgramService.requireManagedProgram(actorId, programId);
		return responses(materialRepository.findByProgramIdOrderByWeekNumberAscCreatedAtAsc(programId));
	}

	/**
	 * Stores the file with the uploads' own checks (type, size, signature) under the coordinator's id but no startup,
	 * so it stays off every file list, and adds it to the week. A week not saved yet is 404.
	 */
	@Transactional
	public ProgramWeekMaterialResponse upload(UUID actorId, UUID programId, int week, MultipartFile file) {
		coordinatorProgramService.requireSettingsEditor(actorId, programId);
		if (programWeekRepository.findByProgramIdAndWeekNumber(programId, week).isEmpty()) {
			throw new ResourceNotFoundException(Texts.forRequest("error.programWeekNotSaved"));
		}
		if (materialRepository.countByProgramIdAndWeekNumber(programId, week) >= MAX_PER_WEEK) {
			throw new InvalidRequestException(Texts.forRequest("error.programWeekMaterialLimit", MAX_PER_WEEK));
		}
		byte[] bytes;
		try {
			bytes = file.getBytes();
		} catch (IOException error) {
			throw new InvalidRequestException("The uploaded file could not be read.");
		}
		StoredDocumentResponse stored = documentService.store(actorId, null, DocumentKind.WEEK_MATERIAL,
				file.getOriginalFilename(), file.getContentType(), bytes);
		StoredDocument storedFile = storedDocumentRepository.findById(stored.id())
				.orElseThrow(() -> new ResourceNotFoundException("Stored file not found: " + stored.id()));
		// Registered before anything else can fail, so a rollback never leaves the object behind.
		removeObjectIfRolledBack(storedFile.getS3Key());
		ProgramWeekMaterial material = new ProgramWeekMaterial();
		material.setId(UUID.randomUUID());
		material.setProgramId(programId);
		material.setWeekNumber(week);
		material.setDocumentId(storedFile.getId());
		material.setCreatedBy(actorId);
		material.setCreatedAt(Instant.now());
		return ProgramWeekMaterialResponse.of(materialRepository.save(material), storedFile);
	}

	/** Kaldır deletes the file for good: its rows now, the stored object once that has committed. */
	@Transactional
	public void delete(UUID actorId, UUID programId, int week, UUID materialId) {
		coordinatorProgramService.requireSettingsEditor(actorId, programId);
		ProgramWeekMaterial material = materialRepository.findByIdAndProgramId(materialId, programId)
				.filter(found -> found.getWeekNumber() == week)
				.orElseThrow(() -> notFound(materialId));
		materialRepository.delete(material);
		storedDocumentRepository.findById(material.getDocumentId()).ifPresent(file -> {
			storedDocumentRepository.delete(file);
			deleteObjectAfterCommit(file.getS3Key());
		});
	}

	@Transactional(readOnly = true)
	public MaterialContent coordinatorContent(UUID actorId, UUID programId, UUID materialId) {
		coordinatorProgramService.requireManagedProgram(actorId, programId);
		return content(materialRepository.findByIdAndProgramId(materialId, programId)
				.orElseThrow(() -> notFound(materialId)));
	}

	/** {@code programId} picks one of the caller's programs; a mentee's chosen program is used when it is left out. */
	@Transactional(readOnly = true)
	public List<ProgramWeekMaterialResponse> forParticipant(UUID actorId, @Nullable UUID programId) {
		ProgramWeekService.ParticipantWeeks seen = programWeekService.participantWeeks(actorId, programId);
		if (seen.weeks().isEmpty()) {
			return List.of();
		}
		return responses(materialRepository.findByProgramIdAndWeekNumberInOrderByWeekNumberAscCreatedAtAsc(
				seen.programId(), seen.weeks()));
	}

	/** A file of a week the participant cannot see (yet) reads as missing. */
	@Transactional(readOnly = true)
	public MaterialContent participantContent(UUID actorId, @Nullable UUID programId, UUID materialId) {
		ProgramWeekService.ParticipantWeeks seen = programWeekService.participantWeeks(actorId, programId);
		return content(materialRepository.findByIdAndProgramId(materialId, seen.programId())
				.filter(material -> seen.weeks().contains(material.getWeekNumber()))
				.orElseThrow(() -> notFound(materialId)));
	}

	private MaterialContent content(ProgramWeekMaterial material) {
		StoredDocument file = requireFile(material);
		return new MaterialContent(file.getOriginalFilename(), file.getContentType(),
				objectStorage.require(file.getS3Key()));
	}

	private List<ProgramWeekMaterialResponse> responses(List<ProgramWeekMaterial> materials) {
		if (materials.isEmpty()) {
			return List.of();
		}
		Map<UUID, StoredDocument> files = storedDocumentRepository
				.findAllById(materials.stream().map(ProgramWeekMaterial::getDocumentId).toList()).stream()
				.collect(Collectors.toMap(StoredDocument::getId, Function.identity()));
		// A row whose file is gone is left out.
		return materials.stream()
				.flatMap(material -> Optional.ofNullable(files.get(material.getDocumentId()))
						.map(file -> ProgramWeekMaterialResponse.of(material, file)).stream())
				.toList();
	}

	private StoredDocument requireFile(ProgramWeekMaterial material) {
		return storedDocumentRepository.findById(material.getDocumentId())
				.orElseThrow(() -> notFound(material.getId()));
	}

	private static ResourceNotFoundException notFound(UUID materialId) {
		return new ResourceNotFoundException("Week material not found: " + materialId);
	}

	/** An upload whose transaction rolls back takes its stored object with it. */
	private void removeObjectIfRolledBack(String s3Key) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status == STATUS_ROLLED_BACK) {
					deleteObject(s3Key);
				}
			}
		});
	}

	/**
	 * A storage hiccup after the commit leaves an orphaned object rather than a record pointing at nothing. Outside a
	 * transaction (tests) the object goes at once.
	 */
	private void deleteObjectAfterCommit(String s3Key) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			deleteObject(s3Key);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				deleteObject(s3Key);
			}
		});
	}

	private void deleteObject(String s3Key) {
		try {
			objectStorage.delete(s3Key);
		} catch (RuntimeException error) {
			log.warn("Week material object {} remains in storage: {}", s3Key, error.getMessage());
		}
	}
}
