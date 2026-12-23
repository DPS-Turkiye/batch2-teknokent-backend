package com.dps.teknokent.util;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingCadence;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.dto.responses.CoordinatorMeetingListResponse;

/**
 * The meetings list as an Excel file: the columns and words of the Görüşmeler screen with the mentor's expertise next
 * to the name, one row per meeting. What a meeting does not say is an empty cell.
 */
public final class MeetingsExport {

	private static final List<String> HEADERS = List.of(
			"Tarih ve saat", "Süre (dk)", "Program", "Mentör", "Uzmanlık alanı", "Takım", "Konu", "Tür", "Durum");
	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
			.withZone(MeetingSlotTimes.APP_ZONE);

	/** {@code from} and {@code to} are inclusive days in the app's time zone. */
	public record Content(LocalDate from, LocalDate to, List<Line> lines) {
	}

	/** {@code typedAgenda}: the meeting's topic is an agenda somebody typed, which the file leaves out. */
	public record Line(CoordinatorMeetingListResponse.Row meeting, List<String> mentorExpertise, boolean typedAgenda) {
	}

	private MeetingsExport() {
	}

	public static String filename(Content content) {
		return "gorusme-listesi-" + content.from() + "-" + content.to() + ".xlsx";
	}

	public static byte[] write(Content content) {
		return TableExport.xlsx("Görüşmeler", HEADERS, content.lines().stream().map(MeetingsExport::cells).toList());
	}

	private static List<Object> cells(Line line) {
		CoordinatorMeetingListResponse.Row row = line.meeting();
		return List.of(DATE_TIME.format(row.scheduledAt()), row.durationMinutes(), row.programName(),
				text(row.mentorName()), String.join(", ", line.mentorExpertise()), row.organizationName(),
				line.typedAgenda() ? "" : text(row.topic()),
				Stream.of(mode(row.mode()), cadence(row.cadence())).filter(label -> !label.isEmpty())
						.collect(Collectors.joining(" · ")),
				status(row.status()));
	}

	private static String text(@Nullable String value) {
		return value == null ? "" : value;
	}

	private static String mode(@Nullable MeetingMode mode) {
		return switch (mode) {
		case ONLINE -> "Online";
		case IN_PERSON -> "Yüz yüze";
		case NO_PREFERENCE -> "";
		case null -> "";
		};
	}

	private static String cadence(@Nullable MeetingCadence cadence) {
		return switch (cadence) {
		case SINGLE -> "Tek görüşme";
		case REGULAR -> "Düzenli";
		case null -> "";
		};
	}

	private static String status(MeetingListStatus status) {
		return switch (status) {
		case PLANNED -> "Planlandı";
		case HELD -> "Gerçekleşti";
		case UNCONFIRMED -> "Onay bekliyor";
		case NO_SHOW -> "Katılım olmadı";
		case CANCELLED -> "İptal edildi";
		};
	}
}
