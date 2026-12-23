package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MeetingCadence;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.dto.responses.CoordinatorMeetingListResponse.Row;
import com.dps.teknokent.util.MeetingsExport.Line;

class MeetingsExportTest {

	@Test
	void hasTheScreensColumnsWithTurkeyTimeAndTheLengthAsANumber() throws IOException {
		String sheet = sheet(new Line(row("Ayşe Demir", "Finansal model", MeetingMode.ONLINE, MeetingCadence.SINGLE,
				MeetingListStatus.HELD), List.of("Finansman", "Satış"), false));

		assertThat(texts(sheet)).containsExactly(
				"Tarih ve saat", "Süre (dk)", "Program", "Mentör", "Uzmanlık alanı", "Takım", "Konu", "Tür",
				"Durum",
				"10.09.2026 10:00", "METU Stars 2026", "Ayşe Demir", "Finansman, Satış", "Lumen", "Finansal model",
				"Online · Tek görüşme", "Gerçekleşti");
		assertThat(sheet).contains("<c><v>45</v></c>");
	}

	@Test
	void whatAMeetingDoesNotSayIsAnEmptyCell() throws IOException {
		String sheet = sheet(
				new Line(row(null, null, MeetingMode.NO_PREFERENCE, null, MeetingListStatus.UNCONFIRMED), List.of(),
						false),
				new Line(row(null, null, null, MeetingCadence.REGULAR, MeetingListStatus.NO_SHOW), List.of(), false));

		assertThat(texts(sheet)).endsWith(
				"10.09.2026 10:00", "METU Stars 2026", "", "", "Lumen", "", "", "Onay bekliyor",
				"10.09.2026 10:00", "METU Stars 2026", "", "", "Lumen", "", "Düzenli", "Katılım olmadı");
	}

	@Test
	void leavesOutAnAgendaSomebodyTyped() throws IOException {
		String sheet = sheet(new Line(row("Ayşe Demir", "Ortak meselesi", MeetingMode.ONLINE, MeetingCadence.SINGLE,
				MeetingListStatus.HELD), List.of(), true));

		assertThat(sheet).contains("Ayşe Demir").doesNotContain("Ortak meselesi");
	}

	private static Row row(@Nullable String mentor, @Nullable String topic, @Nullable MeetingMode mode,
			@Nullable MeetingCadence cadence, MeetingListStatus status) {
		return new Row(UUID.randomUUID(), Instant.parse("2026-09-10T07:00:00Z"), 45, UUID.randomUUID(),
				"METU Stars 2026", null, mentor, UUID.randomUUID(), "Lumen", topic, mode, cadence, status, null, null,
				false);
	}

	private static List<String> texts(String sheet) {
		return Pattern.compile("<t[^>]*>([^<]*)</t>").matcher(sheet).results()
				.map(match -> match.group(1)).toList();
	}

	private static String sheet(Line... lines) throws IOException {
		var content = new MeetingsExport.Content(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), List.of(lines));
		assertThat(MeetingsExport.filename(content)).isEqualTo("gorusme-listesi-2026-09-01-2026-09-30.xlsx");
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(MeetingsExport.write(content)))) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
					return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
				}
			}
		}
		throw new AssertionError("The workbook has no sheet.");
	}
}
