package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.dto.requests.CreateAdminReportRequest;
import com.dps.teknokent.dto.responses.AdminReportResponse;
import com.dps.teknokent.entity.AdminReport;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.exception.ResourceNotFoundException;
import com.dps.teknokent.repository.AdminReportRepository;
import com.dps.teknokent.repository.ProgramRepository;

@ExtendWith(MockitoExtension.class)
class AdminReportServiceTest {

	private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID COORDINATOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID ATLAS = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID KUZEY = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
	private static final UUID REPORT = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final LocalDate FROM = LocalDate.parse("2026-10-01");
	private static final LocalDate TO = LocalDate.parse("2026-12-22");

	@Mock
	private DomainLookupService domainLookupService;
	@Mock
	private ProgramRepository programRepository;
	@Mock
	private AdminReportRepository adminReportRepository;
	@Mock
	private AdminReportBuilder adminReportBuilder;
	@Mock
	private ObjectStorage objectStorage;
	@Mock
	private StoredObjectCleanup storedObjectCleanup;

	@InjectMocks
	private AdminReportService service;

	@Test
	void refusesAnyoneWhoIsNotAnAdmin() {
		when(domainLookupService.requireUser(COORDINATOR)).thenReturn(user(COORDINATOR, UserRole.COORDINATOR));

		assertThatThrownBy(() -> service.create(COORDINATOR, request(List.of(ATLAS), FROM, TO, null)))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("403");
		assertThatThrownBy(() -> service.list(COORDINATOR)).isInstanceOf(ResponseStatusException.class);
		verifyNoInteractions(adminReportBuilder, objectStorage, adminReportRepository);
	}

	@Test
	void refusesAPeriodThatEndsBeforeItStarts() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));

		assertThatThrownBy(() -> service.create(ADMIN, request(List.of(ATLAS), TO, FROM, null)))
				.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(adminReportBuilder, objectStorage);
	}

	@Test
	void refusesDaysThatCanOnlyBeATypo() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));

		assertThatThrownBy(() -> service.create(ADMIN,
				request(List.of(ATLAS), LocalDate.of(1999, 12, 31), TO, null)))
				.isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.create(ADMIN, request(List.of(ATLAS), FROM, LocalDate.MAX, null)))
				.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(adminReportBuilder, objectStorage);
	}

	@Test
	void answersNotFoundWhenAProgramDoesNotExist() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		when(programRepository.findAllById(any())).thenReturn(List.of(program(ATLAS, "Atlas")));

		assertThatThrownBy(() -> service.create(ADMIN, request(List.of(ATLAS, KUZEY), FROM, TO, null)))
				.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(adminReportBuilder, objectStorage);
	}

	@Test
	void answersUnavailableWithoutFileStorage() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		when(programRepository.findAllById(any())).thenReturn(List.of(program(ATLAS, "Atlas")));
		when(objectStorage.isConfigured()).thenReturn(false);

		assertThatThrownBy(() -> service.create(ADMIN, request(List.of(ATLAS), FROM, TO, null)))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("503");
		verifyNoInteractions(adminReportBuilder);
	}

	@Test
	void writesBothFilesOnceAndKeepsWhatTheyWereMadeWith() {
		AppUser admin = user(ADMIN, UserRole.ADMIN);
		when(domainLookupService.requireUser(ADMIN)).thenReturn(admin);
		when(programRepository.findAllById(any()))
				.thenReturn(List.of(program(KUZEY, "Kuzey Hızlandırma"), program(ATLAS, "Atlas Girişim")));
		when(objectStorage.isConfigured()).thenReturn(true);
		when(adminReportBuilder.build(eq(ADMIN), any(), any())).thenReturn(AdminReportSamples.full(true, false));
		when(adminReportRepository.save(any())).thenAnswer(call -> call.getArgument(0));

		AdminReportResponse response = service.create(ADMIN,
				request(List.of(KUZEY, ATLAS, KUZEY), FROM, TO, "  Yönetim toplantısı  "));

		ArgumentCaptor<AdminReportBuilder.Request> asked = ArgumentCaptor.forClass(AdminReportBuilder.Request.class);
		verify(adminReportBuilder).build(eq(ADMIN), asked.capture(), any(Instant.class));
		assertThat(asked.getValue().programs()).extracting(Program::getName)
				.containsExactly("Atlas Girişim", "Kuzey Hızlandırma");
		assertThat(asked.getValue().note()).isEqualTo("Yönetim toplantısı");
		assertThat(asked.getValue().comments()).isFalse();

		ArgumentCaptor<AdminReport> saved = ArgumentCaptor.forClass(AdminReport.class);
		verify(adminReportRepository).save(saved.capture());
		AdminReport report = saved.getValue();
		assertThat(report.getProgramNames()).isEqualTo("Atlas Girişim, Kuzey Hızlandırma");
		assertThat(report.getPeriodFrom()).isEqualTo(FROM);
		assertThat(report.getPeriodTo()).isEqualTo(TO);
		assertThat(report.isIncludeScores()).isTrue();
		assertThat(report.isIncludeComments()).isFalse();
		assertThat(report.getCreatedBy()).isSameAs(admin);
		assertThat(report.getPdfKey()).isEqualTo("admin-reports/" + report.getId() + "/rapor.pdf");
		assertThat(report.getXlsxKey()).isEqualTo("admin-reports/" + report.getId() + "/rapor.xlsx");
		verify(objectStorage).put(eq(report.getPdfKey()), any(), eq("application/pdf"));
		verify(objectStorage).put(eq(report.getXlsxKey()), any(),
				eq("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
		verify(storedObjectCleanup).deleteIfRolledBack(report.getPdfKey());
		verify(storedObjectCleanup).deleteIfRolledBack(report.getXlsxKey());
		assertThat(response.createdBy()).isEqualTo("Demo ADMIN");
		assertThat(response.note()).isEqualTo("Yönetim toplantısı");
	}

	@Test
	void aBlankNoteIsNoNote() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		when(programRepository.findAllById(any())).thenReturn(List.of(program(ATLAS, "Atlas")));
		when(objectStorage.isConfigured()).thenReturn(true);
		when(adminReportBuilder.build(eq(ADMIN), any(), any())).thenReturn(AdminReportSamples.empty());
		when(adminReportRepository.save(any())).thenAnswer(call -> call.getArgument(0));

		assertThat(service.create(ADMIN, request(List.of(ATLAS), FROM, TO, "   ")).note()).isNull();
	}

	@Test
	void listsEveryReportWithItsCreatorOrNobodyOnceTheAccountIsGone() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		AdminReport orphan = saved(REPORT);
		orphan.setCreatedBy(null);
		when(adminReportRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(orphan));

		assertThat(service.list(ADMIN)).singleElement().satisfies(row -> {
			assertThat(row.id()).isEqualTo(REPORT);
			assertThat(row.createdBy()).isNull();
			assertThat(row.programNames()).isEqualTo("Atlas Girişim");
		});
	}

	@Test
	void opensAReportsFilesFromStorageUnderTheirPeriodsName() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		AdminReport report = saved(REPORT);
		when(adminReportRepository.findById(REPORT)).thenReturn(Optional.of(report));
		when(objectStorage.require(report.getPdfKey())).thenReturn(new byte[] { 1 });
		when(objectStorage.require(report.getXlsxKey())).thenReturn(new byte[] { 2 });

		AdminReportService.ReportFile pdf = service.pdf(ADMIN, REPORT);
		AdminReportService.ReportFile xlsx = service.xlsx(ADMIN, REPORT);

		assertThat(pdf.filename()).isEqualTo("menton-rapor-2026-10-01-2026-12-22.pdf");
		assertThat(pdf.bytes()).containsExactly(1);
		assertThat(xlsx.filename()).isEqualTo("menton-rapor-2026-10-01-2026-12-22.xlsx");
		assertThat(xlsx.bytes()).containsExactly(2);
	}

	@Test
	void anUnknownReportIsNotFound() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		when(adminReportRepository.findById(REPORT)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.delete(ADMIN, REPORT)).isInstanceOf(ResourceNotFoundException.class);
		verify(adminReportRepository, never()).delete(any());
	}

	@Test
	void deletingRemovesTheRowAndItsFilesOnceCommitted() {
		when(domainLookupService.requireUser(ADMIN)).thenReturn(user(ADMIN, UserRole.ADMIN));
		AdminReport report = saved(REPORT);
		when(adminReportRepository.findById(REPORT)).thenReturn(Optional.of(report));

		service.delete(ADMIN, REPORT);

		verify(adminReportRepository).delete(report);
		verify(storedObjectCleanup).deleteAfterCommit(report.getPdfKey());
		verify(storedObjectCleanup).deleteAfterCommit(report.getXlsxKey());
	}

	private static CreateAdminReportRequest request(List<UUID> programs, LocalDate from, LocalDate to,
			String note) {
		return new CreateAdminReportRequest(null, programs, from, to, note, true, false);
	}

	private static AdminReport saved(UUID id) {
		AdminReport report = new AdminReport();
		report.setId(id);
		report.setProgramNames("Atlas Girişim");
		report.setPeriodFrom(FROM);
		report.setPeriodTo(TO);
		report.setPdfKey("admin-reports/" + id + "/rapor.pdf");
		report.setXlsxKey("admin-reports/" + id + "/rapor.xlsx");
		report.setCreatedBy(user(ADMIN, UserRole.ADMIN));
		report.setCreatedAt(Instant.parse("2026-12-22T09:00:00Z"));
		return report;
	}

	private static Program program(UUID id, String name) {
		Program program = new Program();
		program.setId(id);
		program.setName(name);
		return program;
	}

	private static AppUser user(UUID id, UserRole role) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setFullName("Demo " + role);
		user.setRole(role);
		user.setStatus(UserAccountStatus.APPROVED);
		return user;
	}
}
