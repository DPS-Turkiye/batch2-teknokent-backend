package com.dps.teknokent.service;

import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.dps.teknokent.domain.DefaultInstitution;
import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.dto.requests.InstitutionRequest;
import com.dps.teknokent.dto.responses.InstitutionResponse;
import com.dps.teknokent.dto.responses.ProgramInstitutionResponse;
import com.dps.teknokent.dto.responses.StoredDocumentResponse;
import com.dps.teknokent.entity.Institution;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.exception.ConflictException;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.InstitutionProgramCount;
import com.dps.teknokent.repository.InstitutionRepository;
import com.dps.teknokent.repository.ProgramRepository;
import com.dps.teknokent.repository.StoredDocumentRepository;
import com.dps.teknokent.security.AdminAccess;
import com.dps.teknokent.util.TextUtils;
import com.dps.teknokent.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * The institutions programs run for (Trello #165). Only admins add, edit and delete them, and move a program from one
 * to another. Program screens show their program's institution; the logo is the one thing anybody can read, since
 * mail programs fetch it without signing in.
 */
@Service
@RequiredArgsConstructor
public class InstitutionService {

	private final DomainLookupService domainLookupService;
	private final InstitutionRepository institutionRepository;
	private final ProgramRepository programRepository;
	private final DocumentService documentService;
	private final StoredDocumentRepository storedDocumentRepository;
	private final ObjectStorage objectStorage;
	private final StoredObjectCleanup storedObjectCleanup;

	/**
	 * Logos already read from storage, by file id, so the open logo address does not read storage on every request.
	 * A new logo is a new file id, so an entry never goes stale; the oldest of {@value #CACHED_LOGOS} go first.
	 */
	private final Map<UUID, Logo> cachedLogos = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<UUID, Logo> eldest) {
			return size() > CACHED_LOGOS;
		}
	});

	private static final int CACHED_LOGOS = 32;

	/**
	 * An institution's logo as stored: an image the upload checks accepted (PNG, JPEG or WebP). {@code version} is
	 * the file's id, which changes with the logo.
	 */
	@SuppressWarnings("ArrayRecordComponent") // Carries the image's bytes to the controller; never compared or hashed.
	public record Logo(String version, String contentType, byte[] bytes) {
	}

	@Transactional(readOnly = true)
	public List<InstitutionResponse> list(UUID actorId) {
		requireAdmin(actorId);
		Map<UUID, Long> counts = programRepository.countByInstitution().stream()
				.collect(Collectors.toMap(InstitutionProgramCount::getInstitutionId,
						InstitutionProgramCount::getProgramCount));
		return institutionRepository.findAllByOrderByNameAsc().stream()
				.map(institution -> toResponse(institution, counts.getOrDefault(institution.getId(), 0L)))
				.toList();
	}

	@Transactional
	public InstitutionResponse create(UUID actorId, InstitutionRequest request) {
		requireAdmin(actorId);
		Instant now = Instant.now();
		Institution institution = new Institution();
		institution.setId(UUID.randomUUID());
		institution.setName(uniqueName(request.name(), null));
		institution.setKind(request.kind());
		institution.setCreatedAt(now);
		institution.setCreatedBy(actorId);
		institution.setUpdatedAt(now);
		return toResponse(saveName(institution), 0);
	}

	@Transactional
	public InstitutionResponse update(UUID actorId, UUID institutionId, InstitutionRequest request) {
		requireAdmin(actorId);
		Institution institution = lockForChange(institutionId);
		institution.setName(uniqueName(request.name(), institutionId));
		institution.setKind(request.kind());
		institution.setUpdatedAt(Instant.now());
		return toResponse(saveName(institution), programRepository.countByInstitutionId(institutionId));
	}

	/** Only an institution no program uses goes, and never ODTÜ Teknokent; its logo goes with it. */
	@Transactional
	public void delete(UUID actorId, UUID institutionId) {
		requireAdmin(actorId);
		Institution institution = lockForChange(institutionId);
		if (DefaultInstitution.is(institutionId)) {
			throw new ConflictException(Texts.forRequest("error.programInstitutionDefault"));
		}
		if (programRepository.countByInstitutionId(institutionId) > 0) {
			throw new ConflictException(Texts.forRequest("error.programInstitutionInUse"));
		}
		UUID logo = institution.getLogoDocumentId();
		institutionRepository.delete(institution);
		institutionRepository.flush();
		deleteLogoFile(logo);
	}

	/**
	 * Stores the image with the uploads' own checks (type, size, signature) under the admin's id but no startup, so it
	 * stays off every file list, and replaces the old logo, which goes once this has committed.
	 */
	@Transactional
	public InstitutionResponse uploadLogo(UUID actorId, UUID institutionId, MultipartFile file) {
		requireAdmin(actorId);
		Institution institution = lockForChange(institutionId);
		byte[] bytes;
		try {
			bytes = file.getBytes();
		} catch (IOException error) {
			throw new InvalidRequestException("The uploaded file could not be read.");
		}
		StoredDocumentResponse stored = documentService.store(actorId, null, DocumentKind.INSTITUTION_LOGO,
				file.getOriginalFilename(), file.getContentType(), bytes);
		StoredDocument storedFile = storedDocumentRepository.findById(stored.id())
				.orElseThrow(() -> new ResourceNotFoundException("Stored file not found: " + stored.id()));
		// Registered before anything else can fail, so a rollback never leaves the object behind.
		storedObjectCleanup.deleteIfRolledBack(storedFile.getS3Key());
		UUID previous = institution.getLogoDocumentId();
		institution.setLogoDocumentId(storedFile.getId());
		institution.setUpdatedAt(Instant.now());
		institutionRepository.saveAndFlush(institution);
		deleteLogoFile(previous);
		return toResponse(institution, programRepository.countByInstitutionId(institutionId));
	}

	@Transactional
	public InstitutionResponse removeLogo(UUID actorId, UUID institutionId) {
		requireAdmin(actorId);
		Institution institution = lockForChange(institutionId);
		UUID previous = institution.getLogoDocumentId();
		institution.setLogoDocumentId(null);
		institution.setUpdatedAt(Instant.now());
		institutionRepository.saveAndFlush(institution);
		deleteLogoFile(previous);
		return toResponse(institution, programRepository.countByInstitutionId(institutionId));
	}

	/** Moves a program, archived ones included, to another institution; its people and data stay as they are. */
	@Transactional
	public ProgramInstitutionResponse moveProgram(UUID actorId, UUID programId, UUID institutionId) {
		requireAdmin(actorId);
		Program program = programRepository.findByIdForUpdate(programId)
				.orElseThrow(() -> new ResourceNotFoundException("Program not found: " + programId));
		Institution institution = require(institutionId);
		program.setInstitutionId(institution.getId());
		programRepository.save(program);
		return toProgramInstitution(institution);
	}

	/**
	 * The institution a program is being put under, share-locked until the transaction ends so it cannot be deleted
	 * meanwhile. An id that names no institution reads as 404, in the caller's language.
	 */
	@Transactional
	public Institution require(UUID institutionId) {
		return institutionRepository.findByIdForShare(institutionId).orElseThrow(InstitutionService::notFound);
	}

	/** Each program's institution by program id, in one query: for lists of programs. */
	@Transactional(readOnly = true)
	public Map<UUID, ProgramInstitutionResponse> ofPrograms(Collection<Program> programs) {
		Map<UUID, ProgramInstitutionResponse> byInstitution = institutionRepository
				.findAllById(programs.stream().map(Program::getInstitutionId).distinct().toList()).stream()
				.collect(Collectors.toMap(Institution::getId, InstitutionService::toProgramInstitution));
		return programs.stream()
				.filter(program -> byInstitution.containsKey(program.getInstitutionId()))
				.collect(Collectors.toMap(Program::getId, program -> byInstitution.get(program.getInstitutionId()),
						(first, second) -> first));
	}

	/** The current logo of an institution, for anybody; an institution without one reads as missing. */
	@Transactional(readOnly = true)
	public Logo logo(UUID institutionId) {
		StoredDocument file = institutionRepository.findById(institutionId)
				.map(Institution::getLogoDocumentId)
				.flatMap(storedDocumentRepository::findById)
				.filter(found -> found.getKind() == DocumentKind.INSTITUTION_LOGO)
				.orElseThrow(() -> new ResourceNotFoundException("Logo not found: " + institutionId));
		Logo cached = cachedLogos.get(file.getId());
		if (cached != null) {
			return cached;
		}
		Logo logo = new Logo(file.getId().toString(), file.getContentType(), objectStorage.require(file.getS3Key()));
		cachedLogos.put(file.getId(), logo);
		return logo;
	}

	/**
	 * The logo's address on the backend, readable without sign-in. The file's id is in it, so a new logo is a new
	 * address and caches never show the old one.
	 */
	static @Nullable String logoPath(Institution institution) {
		UUID logo = institution.getLogoDocumentId();
		return logo == null ? null : "/api/public/institutions/" + institution.getId() + "/logo?v=" + logo;
	}

	static ProgramInstitutionResponse toProgramInstitution(Institution institution) {
		return new ProgramInstitutionResponse(institution.getId(), institution.getName(), institution.getKind(),
				logoPath(institution), DefaultInstitution.is(institution.getId()));
	}

	private static InstitutionResponse toResponse(Institution institution, long programCount) {
		return new InstitutionResponse(institution.getId(), institution.getName(), institution.getKind(),
				logoPath(institution), DefaultInstitution.is(institution.getId()), programCount);
	}

	private Institution lockForChange(UUID institutionId) {
		return institutionRepository.findByIdForUpdate(institutionId).orElseThrow(InstitutionService::notFound);
	}

	private static ResourceNotFoundException notFound() {
		return new ResourceNotFoundException(Texts.forRequest("error.programInstitutionNotFound"));
	}

	private void requireAdmin(UUID actorId) {
		AdminAccess.requireAdmin(domainLookupService.requireUser(actorId));
	}

	private String uniqueName(String raw, @Nullable UUID except) {
		String name = TextUtils.cleanName(raw);
		if (name.isEmpty()) {
			throw new InvalidRequestException(Texts.forRequest("error.programInstitutionNameRequired"));
		}
		String key = name.toLowerCase(Locale.ROOT);
		boolean taken = institutionRepository.findAll().stream()
				.anyMatch(other -> !other.getId().equals(except)
						&& other.getName().toLowerCase(Locale.ROOT).equals(key));
		if (taken) {
			throw new ConflictException(Texts.forRequest("error.programInstitutionNameTaken"));
		}
		return name;
	}

	/** Two admins adding the same name at once: the unique index refuses the second. */
	private Institution saveName(Institution institution) {
		try {
			return institutionRepository.saveAndFlush(institution);
		} catch (DataIntegrityViolationException clash) {
			throw new ConflictException(Texts.forRequest("error.programInstitutionNameTaken"));
		}
	}

	private void deleteLogoFile(@Nullable UUID documentId) {
		if (documentId == null) {
			return;
		}
		storedDocumentRepository.findById(documentId)
				.filter(file -> file.getKind() == DocumentKind.INSTITUTION_LOGO)
				.ifPresent(file -> {
					storedDocumentRepository.delete(file);
					storedObjectCleanup.deleteAfterCommit(file.getS3Key());
				});
	}
}
