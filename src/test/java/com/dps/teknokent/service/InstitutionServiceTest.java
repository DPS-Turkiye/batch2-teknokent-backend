package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.DefaultInstitution;
import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.InstitutionKind;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.InstitutionRequest;
import com.dps.teknokent.dto.responses.InstitutionResponse;
import com.dps.teknokent.dto.responses.ProgramInstitutionResponse;
import com.dps.teknokent.dto.responses.StoredDocumentResponse;
import com.dps.teknokent.entity.AppUser;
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

@ExtendWith(MockitoExtension.class)
class InstitutionServiceTest {

	private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID COORDINATOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID BILKENT = UUID.fromString("00000000-0000-0000-0000-000000000b11");
	private static final UUID PROGRAM = UUID.fromString("00000000-0000-0000-0000-000000000010");
	private static final UUID OLD_LOGO = UUID.fromString("00000000-0000-0000-0000-0000000001a0");
	private static final UUID NEW_LOGO = UUID.fromString("00000000-0000-0000-0000-0000000001a1");

	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private InstitutionRepository institutionRepository;
	@Mock
	private ProgramRepository programRepository;
	@Mock
	private DocumentService documentService;
	@Mock
	private StoredDocumentRepository storedDocumentRepository;
	@Mock
	private ObjectStorage objectStorage;
	@Mock
	private StoredObjectCleanup storedObjectCleanup;
	@InjectMocks
	private InstitutionService service;

	@Test
	void listsEveryInstitutionWithItsProgramCountAndMarksTheDefault() {
		asAdmin();
		Institution teknokent = institution(DefaultInstitution.ID, "ODTÜ Teknokent", InstitutionKind.TECHNOPARK);
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findAllByOrderByNameAsc()).thenReturn(List.of(bilkent, teknokent));
		when(programRepository.countByInstitution()).thenReturn(List.of(count(DefaultInstitution.ID, 7)));

		List<InstitutionResponse> rows = service.list(ADMIN);

		assertThat(rows).containsExactly(
				new InstitutionResponse(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY,
						"/api/public/institutions/" + BILKENT + "/logo?v=" + OLD_LOGO, false, 0),
				new InstitutionResponse(DefaultInstitution.ID, "ODTÜ Teknokent", InstitutionKind.TECHNOPARK, null,
						true, 7));
	}

	@Test
	void onlyAnApprovedAdminManagesInstitutions() {
		AppUser coordinator = user(COORDINATOR, UserRole.COORDINATOR);
		when(domainLookupService.requireUser(COORDINATOR)).thenReturn(coordinator);
		InstitutionRequest request = new InstitutionRequest(null, "Bilkent", InstitutionKind.UNIVERSITY);
		MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", new byte[] { 1 });

		assertForbidden(() -> service.list(COORDINATOR));
		assertForbidden(() -> service.create(COORDINATOR, request));
		assertForbidden(() -> service.update(COORDINATOR, BILKENT, request));
		assertForbidden(() -> service.delete(COORDINATOR, BILKENT));
		assertForbidden(() -> service.uploadLogo(COORDINATOR, BILKENT, file));
		assertForbidden(() -> service.removeLogo(COORDINATOR, BILKENT));
		assertForbidden(() -> service.moveProgram(COORDINATOR, PROGRAM, BILKENT));
		verify(institutionRepository, never()).saveAndFlush(any());
		verify(programRepository, never()).save(any());
	}

	@Test
	void addsAnInstitutionUnderItsCleanedName() {
		asAdmin();
		when(institutionRepository.findAll()).thenReturn(List.of());
		when(institutionRepository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

		InstitutionResponse created = service.create(ADMIN,
				new InstitutionRequest(null, "  Bilkent​   Cyberpark ", InstitutionKind.TECHNOPARK));

		ArgumentCaptor<Institution> saved = ArgumentCaptor.forClass(Institution.class);
		verify(institutionRepository).saveAndFlush(saved.capture());
		assertThat(saved.getValue().getName()).isEqualTo("Bilkent Cyberpark");
		assertThat(saved.getValue().getKind()).isEqualTo(InstitutionKind.TECHNOPARK);
		assertThat(saved.getValue().getCreatedBy()).isEqualTo(ADMIN);
		assertThat(created.name()).isEqualTo("Bilkent Cyberpark");
		assertThat(created.isDefault()).isFalse();
		assertThat(created.programCount()).isZero();
	}

	@Test
	void refusesANameTakenInAnyCaseOrOnlyInvisibleCharacters() {
		asAdmin();
		when(institutionRepository.findAll()).thenReturn(
				List.of(institution(DefaultInstitution.ID, "ODTÜ Teknokent", InstitutionKind.TECHNOPARK)));

		assertThatThrownBy(() -> service.create(ADMIN,
				new InstitutionRequest(null, "odtü teknokent", InstitutionKind.UNIVERSITY)))
				.isInstanceOf(ConflictException.class);
		assertThatThrownBy(() -> service.create(ADMIN,
				new InstitutionRequest(null, "​​", InstitutionKind.UNIVERSITY)))
				.isInstanceOf(InvalidRequestException.class);
		verify(institutionRepository, never()).saveAndFlush(any());
	}

	@Test
	void aNameAddedAtTheSameMomentElsewhereIsAConflict() {
		asAdmin();
		when(institutionRepository.findAll()).thenReturn(List.of());
		when(institutionRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("unique"));

		assertThatThrownBy(() -> service.create(ADMIN,
				new InstitutionRequest(null, "Bilkent", InstitutionKind.UNIVERSITY)))
				.isInstanceOf(ConflictException.class);
	}

	@Test
	void editingKeepsItsOwnNameAvailableAndChangesTheKind() {
		asAdmin();
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.of(bilkent));
		when(institutionRepository.findAll()).thenReturn(List.of(bilkent));
		when(institutionRepository.saveAndFlush(bilkent)).thenReturn(bilkent);
		when(programRepository.countByInstitutionId(BILKENT)).thenReturn(2L);

		InstitutionResponse updated = service.update(ADMIN, BILKENT,
				new InstitutionRequest(null, "BILKENT", InstitutionKind.INCUBATOR));

		assertThat(updated.name()).isEqualTo("BILKENT");
		assertThat(updated.kind()).isEqualTo(InstitutionKind.INCUBATOR);
		assertThat(updated.programCount()).isEqualTo(2);
	}

	@Test
	void anUnknownInstitutionIsNotFound() {
		asAdmin();
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.update(ADMIN, BILKENT,
				new InstitutionRequest(null, "Bilkent", InstitutionKind.UNIVERSITY)))
				.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void theDefaultInstitutionIsNeverDeleted() {
		asAdmin();
		when(institutionRepository.findByIdForUpdate(DefaultInstitution.ID)).thenReturn(Optional.of(
				institution(DefaultInstitution.ID, "ODTÜ Teknokent", InstitutionKind.TECHNOPARK)));

		assertThatThrownBy(() -> service.delete(ADMIN, DefaultInstitution.ID)).isInstanceOf(ConflictException.class);
		verify(institutionRepository, never()).delete(any());
	}

	@Test
	void anInstitutionWithProgramsIsNotDeleted() {
		asAdmin();
		when(institutionRepository.findByIdForUpdate(BILKENT))
				.thenReturn(Optional.of(institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY)));
		when(programRepository.countByInstitutionId(BILKENT)).thenReturn(1L);

		assertThatThrownBy(() -> service.delete(ADMIN, BILKENT)).isInstanceOf(ConflictException.class);
		verify(institutionRepository, never()).delete(any());
	}

	@Test
	void deletingAnEmptyInstitutionTakesItsLogoAfterTheCommit() {
		asAdmin();
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.of(bilkent));
		when(programRepository.countByInstitutionId(BILKENT)).thenReturn(0L);
		StoredDocument logo = logoFile(OLD_LOGO, "institution-logos/old.png");
		when(storedDocumentRepository.findById(OLD_LOGO)).thenReturn(Optional.of(logo));

		service.delete(ADMIN, BILKENT);

		verify(institutionRepository).delete(bilkent);
		verify(storedDocumentRepository).delete(logo);
		verify(storedObjectCleanup).deleteAfterCommit("institution-logos/old.png");
	}

	@Test
	void aNewLogoReplacesTheOldOneAndIsUndoneOnRollback() {
		asAdmin();
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.of(bilkent));
		byte[] png = { (byte) 0x89, 'P', 'N', 'G' };
		when(documentService.store(ADMIN, null, DocumentKind.INSTITUTION_LOGO, "logo.png", "image/png", png))
				.thenReturn(new StoredDocumentResponse(NEW_LOGO, ADMIN, null, DocumentKind.INSTITUTION_LOGO,
						"logo.png", "image/png", 4, Instant.EPOCH));
		when(storedDocumentRepository.findById(NEW_LOGO))
				.thenReturn(Optional.of(logoFile(NEW_LOGO, "institution-logos/new.png")));
		StoredDocument old = logoFile(OLD_LOGO, "institution-logos/old.png");
		when(storedDocumentRepository.findById(OLD_LOGO)).thenReturn(Optional.of(old));

		InstitutionResponse updated = service.uploadLogo(ADMIN, BILKENT,
				new MockMultipartFile("file", "logo.png", "image/png", png));

		assertThat(bilkent.getLogoDocumentId()).isEqualTo(NEW_LOGO);
		assertThat(updated.logoPath()).isEqualTo("/api/public/institutions/" + BILKENT + "/logo?v=" + NEW_LOGO);
		verify(storedObjectCleanup).deleteIfRolledBack("institution-logos/new.png");
		verify(storedDocumentRepository).delete(old);
		verify(storedObjectCleanup).deleteAfterCommit("institution-logos/old.png");
	}

	@Test
	void removingTheLogoLeavesTheNameOnly() {
		asAdmin();
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.of(bilkent));
		when(storedDocumentRepository.findById(OLD_LOGO)).thenReturn(Optional.empty());

		InstitutionResponse updated = service.removeLogo(ADMIN, BILKENT);

		assertThat(updated.logoPath()).isNull();
		assertThat(bilkent.getLogoDocumentId()).isNull();
		verify(storedObjectCleanup, never()).deleteAfterCommit(any());
	}

	@Test
	void anotherKindOfFileIsNeverDeletedAsALogo() {
		asAdmin();
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.of(bilkent));
		StoredDocument cv = logoFile(OLD_LOGO, "documents/cv.pdf");
		cv.setKind(DocumentKind.CV);
		when(storedDocumentRepository.findById(OLD_LOGO)).thenReturn(Optional.of(cv));

		service.removeLogo(ADMIN, BILKENT);

		verify(storedDocumentRepository, never()).delete(any());
	}

	@Test
	void movesAProgramToAnotherInstitution() {
		asAdmin();
		Program program = new Program();
		program.setId(PROGRAM);
		when(programRepository.findByIdForUpdate(PROGRAM)).thenReturn(Optional.of(program));
		when(institutionRepository.findByIdForShare(BILKENT))
				.thenReturn(Optional.of(institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY)));

		ProgramInstitutionResponse moved = service.moveProgram(ADMIN, PROGRAM, BILKENT);

		assertThat(program.getInstitutionId()).isEqualTo(BILKENT);
		verify(programRepository).save(program);
		assertThat(moved).isEqualTo(
				new ProgramInstitutionResponse(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY, null, false));
	}

	@Test
	void movingAnUnknownProgramOrToAnUnknownInstitutionChangesNothing() {
		asAdmin();
		when(programRepository.findByIdForUpdate(PROGRAM)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.moveProgram(ADMIN, PROGRAM, BILKENT))
				.isInstanceOf(ResourceNotFoundException.class);

		Program program = new Program();
		program.setId(PROGRAM);
		when(programRepository.findByIdForUpdate(PROGRAM)).thenReturn(Optional.of(program));
		when(institutionRepository.findByIdForShare(BILKENT)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.moveProgram(ADMIN, PROGRAM, BILKENT))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThat(program.getInstitutionId()).isEqualTo(DefaultInstitution.ID);
		verify(programRepository, never()).save(any());
	}

	@Test
	void eachProgramGetsItsInstitutionFromOneLookup() {
		Program first = programOf(UUID.randomUUID(), DefaultInstitution.ID);
		Program second = programOf(UUID.randomUUID(), BILKENT);
		Program third = programOf(UUID.randomUUID(), BILKENT);
		when(institutionRepository.findAllById(List.of(DefaultInstitution.ID, BILKENT))).thenReturn(List.of(
				institution(DefaultInstitution.ID, "ODTÜ Teknokent", InstitutionKind.TECHNOPARK),
				institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY)));

		Map<UUID, ProgramInstitutionResponse> institutions = service.ofPrograms(List.of(first, second, third));

		assertThat(institutions.get(first.getId()).isDefault()).isTrue();
		assertThat(institutions.get(second.getId()).name()).isEqualTo("Bilkent");
		assertThat(institutions.get(third.getId()).name()).isEqualTo("Bilkent");
	}

	@Test
	void aProgramWhoseInstitutionCannotBeReadIsLeftOut() {
		Program known = programOf(UUID.randomUUID(), BILKENT);
		Program orphan = programOf(UUID.randomUUID(), UUID.randomUUID());
		when(institutionRepository.findAllById(List.of(BILKENT, orphan.getInstitutionId())))
				.thenReturn(List.of(institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY)));

		Map<UUID, ProgramInstitutionResponse> institutions = service.ofPrograms(List.of(known, orphan, known));

		assertThat(institutions).containsOnlyKeys(known.getId());
	}

	@Test
	void anUnreadableUploadStoresNothing() throws Exception {
		asAdmin();
		when(institutionRepository.findByIdForUpdate(BILKENT))
				.thenReturn(Optional.of(institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY)));
		MultipartFile broken = mock(MultipartFile.class);
		when(broken.getBytes()).thenThrow(new IOException("connection reset"));

		assertThatThrownBy(() -> service.uploadLogo(ADMIN, BILKENT, broken))
				.isInstanceOf(InvalidRequestException.class);
		verify(documentService, never()).store(any(), any(), any(), any(), any(), any());
	}

	@Test
	void aStoredLogoThatCannotBeFoundAgainLeavesTheInstitutionAsItWas() {
		asAdmin();
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findByIdForUpdate(BILKENT)).thenReturn(Optional.of(bilkent));
		byte[] png = { (byte) 0x89, 'P', 'N', 'G' };
		when(documentService.store(ADMIN, null, DocumentKind.INSTITUTION_LOGO, "logo.png", "image/png", png))
				.thenReturn(new StoredDocumentResponse(NEW_LOGO, ADMIN, null, DocumentKind.INSTITUTION_LOGO,
						"logo.png", "image/png", 4, Instant.EPOCH));
		when(storedDocumentRepository.findById(NEW_LOGO)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.uploadLogo(ADMIN, BILKENT,
				new MockMultipartFile("file", "logo.png", "image/png", png)))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThat(bilkent.getLogoDocumentId()).isEqualTo(OLD_LOGO);
		verify(institutionRepository, never()).saveAndFlush(any());
	}

	@Test
	void theLogoIsReadForAnybodyAndAMissingOneIsNotFound() {
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(NEW_LOGO);
		when(institutionRepository.findById(BILKENT)).thenReturn(Optional.of(bilkent));
		when(storedDocumentRepository.findById(NEW_LOGO))
				.thenReturn(Optional.of(logoFile(NEW_LOGO, "institution-logos/new.png")));
		byte[] png = { (byte) 0x89, 'P', 'N', 'G' };
		when(objectStorage.require("institution-logos/new.png")).thenReturn(png);

		InstitutionService.Logo logo = service.logo(BILKENT);
		InstitutionService.Logo again = service.logo(BILKENT);

		assertThat(logo.version()).isEqualTo(NEW_LOGO.toString());
		assertThat(logo.contentType()).isEqualTo("image/png");
		assertThat(logo.bytes()).isEqualTo(png);
		assertThat(again).isSameAs(logo);
		verify(objectStorage, times(1)).require("institution-logos/new.png");
		verify(domainLookupService, never()).requireUser(any());

		when(institutionRepository.findById(DefaultInstitution.ID)).thenReturn(Optional.of(
				institution(DefaultInstitution.ID, "ODTÜ Teknokent", InstitutionKind.TECHNOPARK)));
		assertThatThrownBy(() -> service.logo(DefaultInstitution.ID)).isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void aLogoIdPointingAtAnotherKindOfFileIsNeverServed() {
		Institution bilkent = institution(BILKENT, "Bilkent", InstitutionKind.UNIVERSITY);
		bilkent.setLogoDocumentId(OLD_LOGO);
		when(institutionRepository.findById(BILKENT)).thenReturn(Optional.of(bilkent));
		StoredDocument cv = logoFile(OLD_LOGO, "documents/cv.pdf");
		cv.setKind(DocumentKind.CV);
		when(storedDocumentRepository.findById(OLD_LOGO)).thenReturn(Optional.of(cv));

		assertThatThrownBy(() -> service.logo(BILKENT)).isInstanceOf(ResourceNotFoundException.class);
		verify(objectStorage, never()).require(eq("documents/cv.pdf"));
	}

	private void asAdmin() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
	}

	private static void assertForbidden(Runnable call) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
				refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
	}

	private static AppUser user(UUID id, UserRole role) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setFullName("Demo");
		user.setRole(role);
		return user;
	}

	private static Institution institution(UUID id, String name, InstitutionKind kind) {
		Institution institution = new Institution();
		institution.setId(id);
		institution.setName(name);
		institution.setKind(kind);
		return institution;
	}

	private static Program programOf(UUID id, UUID institutionId) {
		Program program = new Program();
		program.setId(id);
		program.setInstitutionId(institutionId);
		return program;
	}

	private static StoredDocument logoFile(UUID id, String s3Key) {
		StoredDocument file = new StoredDocument();
		file.setId(id);
		file.setKind(DocumentKind.INSTITUTION_LOGO);
		file.setContentType("image/png");
		file.setS3Key(s3Key);
		return file;
	}

	private static InstitutionProgramCount count(UUID institutionId, long programs) {
		return new InstitutionProgramCount() {
			@Override
			public UUID getInstitutionId() {
				return institutionId;
			}

			@Override
			public long getProgramCount() {
				return programs;
			}
		};
	}
}
