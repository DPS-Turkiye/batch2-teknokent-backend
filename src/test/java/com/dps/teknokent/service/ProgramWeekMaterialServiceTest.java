package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.dto.responses.ProgramWeekMaterialResponse;
import com.dps.teknokent.dto.responses.StoredDocumentResponse;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramWeek;
import com.dps.teknokent.entity.ProgramWeekMaterial;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.ProgramWeekMaterialRepository;
import com.dps.teknokent.repository.ProgramWeekRepository;
import com.dps.teknokent.repository.StoredDocumentRepository;

class ProgramWeekMaterialServiceTest {

	private static final UUID COORDINATOR = UUID.randomUUID();
	private static final UUID OTHER_COORDINATOR = UUID.randomUUID();
	private static final UUID ADMIN = UUID.randomUUID();
	private static final UUID MENTEE = UUID.randomUUID();
	private static final UUID OUTSIDER = UUID.randomUUID();
	private static final UUID PROGRAM_ID = UUID.randomUUID();

	private final CoordinatorProgramService coordinatorPrograms = mock(CoordinatorProgramService.class);
	private final ProgramWeekService programWeeks = mock(ProgramWeekService.class);
	private final ProgramWeekRepository weeks = mock(ProgramWeekRepository.class);
	private final ProgramWeekMaterialRepository materials = mock(ProgramWeekMaterialRepository.class);
	private final StoredDocumentRepository storedDocuments = mock(StoredDocumentRepository.class);
	private final DocumentService documentService = mock(DocumentService.class);
	private final ObjectStorage objectStorage = mock(ObjectStorage.class);
	private ProgramWeekMaterialService service;

	@BeforeEach
	void setUp() {
		service = new ProgramWeekMaterialService(coordinatorPrograms, programWeeks, weeks, materials, storedDocuments,
				documentService, objectStorage);
		Program program = new Program();
		program.setId(PROGRAM_ID);
		when(coordinatorPrograms.requireSettingsEditor(COORDINATOR, PROGRAM_ID)).thenReturn(program);
		when(coordinatorPrograms.requireManagedProgram(COORDINATOR, PROGRAM_ID)).thenReturn(program);
		when(coordinatorPrograms.requireManagedProgram(ADMIN, PROGRAM_ID)).thenReturn(program);
		when(coordinatorPrograms.requireSettingsEditor(ADMIN, PROGRAM_ID))
				.thenThrow(new InvalidRequestException("An admin views program settings"));
		when(coordinatorPrograms.requireSettingsEditor(OTHER_COORDINATOR, PROGRAM_ID))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));
		when(coordinatorPrograms.requireManagedProgram(OTHER_COORDINATOR, PROGRAM_ID))
				.thenThrow(new InvalidRequestException("Only the program coordinator can change this program."));
		when(weeks.findByProgramIdAndWeekNumber(PROGRAM_ID, 3)).thenReturn(Optional.of(new ProgramWeek()));
		when(weeks.findByProgramIdAndWeekNumber(PROGRAM_ID, 4)).thenReturn(Optional.empty());
		when(materials.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		when(programWeeks.participantWeeks(MENTEE, null))
				.thenReturn(new ProgramWeekService.ParticipantWeeks(PROGRAM_ID, Set.of(1, 2)));
		when(programWeeks.participantWeeks(OUTSIDER, PROGRAM_ID)).thenThrow(
				new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the program's participants"));
	}

	@Test
	void theCoordinatorAddsAFileToASavedWeek() {
		StoredDocument file = storedFile("Hafta 3 - Sunum.pptx");
		when(storedDocuments.findById(file.getId())).thenReturn(Optional.of(file));
		when(documentService.store(eq(COORDINATOR), eq(null), eq(DocumentKind.WEEK_MATERIAL),
				eq("Hafta 3 - Sunum.pptx"), eq("application/pdf"), any()))
				.thenReturn(StoredDocumentResponse.fromEntity(file));

		ProgramWeekMaterialResponse added = service.upload(COORDINATOR, PROGRAM_ID, 3, upload("Hafta 3 - Sunum.pptx"));

		ArgumentCaptor<ProgramWeekMaterial> row = ArgumentCaptor.forClass(ProgramWeekMaterial.class);
		verify(materials).save(row.capture());
		assertThat(row.getValue().getProgramId()).isEqualTo(PROGRAM_ID);
		assertThat(row.getValue().getWeekNumber()).isEqualTo(3);
		assertThat(row.getValue().getDocumentId()).isEqualTo(file.getId());
		assertThat(row.getValue().getCreatedBy()).isEqualTo(COORDINATOR);
		assertThat(added.week()).isEqualTo(3);
		assertThat(added.filename()).isEqualTo("Hafta 3 - Sunum.pptx");
		assertThat(added.sizeBytes()).isEqualTo(file.getSizeBytes());
	}

	@Test
	void anAdminOrAnotherProgramsCoordinatorCannotAddOrRemoveFiles() {
		assertThatThrownBy(() -> service.upload(ADMIN, PROGRAM_ID, 3, upload("a.pdf")))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.upload(OTHER_COORDINATOR, PROGRAM_ID, 3, upload("a.pdf")))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.delete(OTHER_COORDINATOR, PROGRAM_ID, 3, UUID.randomUUID()))
				.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(documentService);
		verify(materials, never()).delete(any());
	}

	@Test
	void aWeekNotSavedYetTakesNoFiles() {
		assertThatThrownBy(() -> service.upload(COORDINATOR, PROGRAM_ID, 4, upload("a.pdf")))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(documentService);
	}

	@Test
	void aWeekHoldsAtMostTwentyFiles() {
		when(materials.countByProgramIdAndWeekNumber(PROGRAM_ID, 3)).thenReturn(20L);

		assertThatThrownBy(() -> service.upload(COORDINATOR, PROGRAM_ID, 3, upload("a.pdf")))
				.isInstanceOf(InvalidRequestException.class)
				.hasMessageContaining("20");
		verifyNoInteractions(documentService);
	}

	@Test
	void aFileTheUploadChecksRefuseIsNotAdded() {
		when(documentService.store(any(), any(), any(), any(), any(), any()))
				.thenThrow(new InvalidRequestException("Please upload a PDF, DOCX or XLSX file."));

		assertThatThrownBy(() -> service.upload(COORDINATOR, PROGRAM_ID, 3, upload("virus.exe")))
				.isInstanceOf(InvalidRequestException.class);
		verify(materials, never()).save(any());
	}

	@Test
	void removingAFileDeletesItsRowAndItsStoredObject() {
		StoredDocument file = storedFile("okuma.pdf");
		ProgramWeekMaterial material = material(3, file);
		when(materials.findByIdAndProgramId(material.getId(), PROGRAM_ID)).thenReturn(Optional.of(material));
		when(storedDocuments.findById(file.getId())).thenReturn(Optional.of(file));

		service.delete(COORDINATOR, PROGRAM_ID, 3, material.getId());

		verify(materials).delete(material);
		verify(storedDocuments).delete(file);
		verify(objectStorage).delete(file.getS3Key());
	}

	@Test
	void aFileOfAnotherWeekOrProgramCannotBeRemovedThroughThisWeek() {
		StoredDocument file = storedFile("okuma.pdf");
		ProgramWeekMaterial material = material(2, file);
		when(materials.findByIdAndProgramId(material.getId(), PROGRAM_ID)).thenReturn(Optional.of(material));

		assertThatThrownBy(() -> service.delete(COORDINATOR, PROGRAM_ID, 3, material.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.delete(COORDINATOR, PROGRAM_ID, 3, UUID.randomUUID()))
				.isInstanceOf(ResourceNotFoundException.class);
		verify(materials, never()).delete(any());
		verifyNoInteractions(objectStorage);
	}

	@Test
	void coordinatorsAndAdminsListAndOpenEveryWeeksFiles() {
		StoredDocument file = storedFile("okuma.pdf");
		ProgramWeekMaterial material = material(4, file);
		when(materials.findByProgramIdOrderByWeekNumberAscCreatedAtAsc(PROGRAM_ID)).thenReturn(List.of(material));
		when(materials.findByIdAndProgramId(material.getId(), PROGRAM_ID)).thenReturn(Optional.of(material));
		when(storedDocuments.findAllById(List.of(file.getId()))).thenReturn(List.of(file));
		when(storedDocuments.findById(file.getId())).thenReturn(Optional.of(file));
		when(objectStorage.require(file.getS3Key())).thenReturn("pdf".getBytes(StandardCharsets.UTF_8));

		assertThat(service.ofProgram(ADMIN, PROGRAM_ID)).extracting(ProgramWeekMaterialResponse::id)
				.containsExactly(material.getId());
		ProgramWeekMaterialService.MaterialContent content = service.coordinatorContent(COORDINATOR, PROGRAM_ID,
				material.getId());
		assertThat(content.filename()).isEqualTo("okuma.pdf");
		assertThat(content.bytes()).isEqualTo("pdf".getBytes(StandardCharsets.UTF_8));
		assertThatThrownBy(() -> service.ofProgram(OTHER_COORDINATOR, PROGRAM_ID))
				.isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void aParticipantListsAndDownloadsOnlyTheFilesOfWeeksTheyCanSee() {
		StoredDocument visibleFile = storedFile("hafta-2.pdf");
		ProgramWeekMaterial visible = material(2, visibleFile);
		StoredDocument laterFile = storedFile("hafta-5.pdf");
		ProgramWeekMaterial later = material(5, laterFile);
		when(materials.findByProgramIdAndWeekNumberInOrderByWeekNumberAscCreatedAtAsc(PROGRAM_ID, Set.of(1, 2)))
				.thenReturn(List.of(visible));
		when(storedDocuments.findAllById(List.of(visibleFile.getId()))).thenReturn(List.of(visibleFile));
		when(materials.findByIdAndProgramId(visible.getId(), PROGRAM_ID)).thenReturn(Optional.of(visible));
		when(materials.findByIdAndProgramId(later.getId(), PROGRAM_ID)).thenReturn(Optional.of(later));
		when(storedDocuments.findById(visibleFile.getId())).thenReturn(Optional.of(visibleFile));
		when(objectStorage.require(visibleFile.getS3Key())).thenReturn(new byte[] { 1 });

		assertThat(service.forParticipant(MENTEE, null)).extracting(ProgramWeekMaterialResponse::filename)
				.containsExactly("hafta-2.pdf");
		assertThat(service.participantContent(MENTEE, null, visible.getId()).filename()).isEqualTo("hafta-2.pdf");
		assertThatThrownBy(() -> service.participantContent(MENTEE, null, later.getId()))
				.isInstanceOf(ResourceNotFoundException.class);
		verify(objectStorage, never()).require(laterFile.getS3Key());
	}

	@Test
	void aParticipantWhoSeesNoWeekYetGetsAnEmptyList() {
		when(programWeeks.participantWeeks(MENTEE, null))
				.thenReturn(new ProgramWeekService.ParticipantWeeks(PROGRAM_ID, Set.of()));

		assertThat(service.forParticipant(MENTEE, null)).isEmpty();
		verify(materials, never()).findByProgramIdAndWeekNumberInOrderByWeekNumberAscCreatedAtAsc(any(), any());
	}

	@Test
	void someoneOutsideTheProgramIsRefusedTheListAndEveryFile() {
		assertThatThrownBy(() -> service.forParticipant(OUTSIDER, PROGRAM_ID))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> service.participantContent(OUTSIDER, PROGRAM_ID, UUID.randomUUID()))
				.isInstanceOf(ResponseStatusException.class);
		verify(materials, never()).findByIdAndProgramId(any(), any());
		verify(materials, never()).countByProgramIdAndWeekNumber(any(), anyInt());
		verifyNoInteractions(objectStorage);
	}

	private static MockMultipartFile upload(String name) {
		return new MockMultipartFile("file", name, "application/pdf", "%PDF-1.7".getBytes(StandardCharsets.UTF_8));
	}

	private static StoredDocument storedFile(String name) {
		StoredDocument file = new StoredDocument();
		file.setId(UUID.randomUUID());
		file.setUserId(COORDINATOR);
		file.setKind(DocumentKind.WEEK_MATERIAL);
		file.setOriginalFilename(name);
		file.setContentType("application/pdf");
		file.setSizeBytes(1234);
		file.setS3Key("documents/" + COORDINATOR + "/week-material/" + UUID.randomUUID() + "-" + name);
		file.setCreatedAt(Instant.now());
		return file;
	}

	private static ProgramWeekMaterial material(int week, StoredDocument file) {
		ProgramWeekMaterial material = new ProgramWeekMaterial();
		material.setId(UUID.randomUUID());
		material.setProgramId(PROGRAM_ID);
		material.setWeekNumber(week);
		material.setDocumentId(file.getId());
		material.setCreatedBy(COORDINATOR);
		material.setCreatedAt(Instant.now());
		return material;
	}
}
