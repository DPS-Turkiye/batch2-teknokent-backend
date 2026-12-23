package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.MeetingCancelCategory;
import com.dps.teknokent.domain.MeetingFeedbackSide;
import com.dps.teknokent.domain.MeetingListStatus;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.util.PdfBytes;

class AdminReportDocumentsTest {

	@Test
	void thePdfIsTurkishTextFilledWithTheNumbers() throws IOException {
		byte[] pdf = AdminReportPdf.write(AdminReportSamples.full(true, true));

		assertThat(PdfBytes.looksComplete(pdf)).isTrue();
		String text = flat(text(pdf));
		assertThat(text).contains(
				"MENTON MENTORLUK PLATFORMU",
				"Rapor dönemi: 1 Ekim 2026 – 22 Aralık 2026",
				"YÖNETİCİ NOTU",
				"güz dönemi yönetim toplantısı",
				"toplam 7 girişim",
				"8 mentorluk talebi",
				"9 mentorluk görüşmesi",
				"Tarihi geçmiş 1 görüşmenin",
				"Oğuz Kılıç",
				"4,4 / 5",
				"Pazarlama kanalları için somut bir liste",
				"ortalama katılım %76",
				"programda katılım takibi kullanılmamaktadır",
				"Değer önerisi kanvası",
				"En çok mentorluk verilen destek alanı Finansman olmuştur: 2 görüşme, toplam 2 saat",
				"Görüşmelerin en çok yapıldığı mentor etiketi Büyüme olmuştur: 3 görüşme, toplam 2,75 saat",
				"İş Geliştirme (3), Finansman (2), Ürün Tasarımı (2), Pazarlama (1)",
				"16 görev oluşturulmuş, bunların 11 tanesi tamamlanmıştır",
				"bu alanda kayıt bulunmamaktadır",
				"Mentorluk talep eden girişimler 6 / 7 (%86)",
				"Henüz görüşme yapmayan girişimler 3 / 7 (%43)",
				"Kabul oranı: %63 (8 talebin 5 tanesi)",
				"ortalama 2,5 gün (5 talep)",
				"Gerçekleşti: 5 (%56)",
				"biçimi: çevrim içi (9).",
				"İptal nedenleri: hastalık (1).",
				"programdaki 6 mentordan 3 tanesi (%50)",
				"programa atanmış mentor bulunmamaktadır",
				"Gerçekleşen 5 görüşmenin 4 tanesi (%80)",
				"En çok görüşme yapan girişimler (ilk 4)",
				"Sektörlere göre girişimler Donanım 2",
				"Girişim, Ekim 2026: Fiyatlandırma",
				"Mentor, Ekim 2026: Ekip hazırlıklı geldi, sorular netti.");
	}

	@Test
	void theGeneralPartIsTwoPagesAndTheDetailAndFullListsFollow() throws IOException {
		AdminReportContent report = AdminReportLargeSample.content();
		byte[] pdf = AdminReportPdf.write(report);

		String general = flat(text(pdf, 1, 2));
		assertThat(general).contains("KAPSAM VE DÖNEM", "GENEL GÖRÜNÜM", "Dönemin özet göstergeleri",
				"Oturum katılımı – Atlas Girişim Programı '26", "Henüz görüşme yapmayan girişimler",
				"Aylara göre talepler", "Ekim 2026", "Aralık 2026")
				.doesNotContain("Girişimler mentorluk ihtiyaçlarını");
		assertThat(flat(text(pdf, 3, 3))).startsWith("MENTORLUK TALEPLERİ");

		String all = text(pdf);
		String lists = flat(all.substring(all.indexOf("EK 1:")));
		assertThat(report.teams()).allSatisfy(row -> assertThat(lists).contains(row.team()));
		assertThat(lists).contains("EK 2: MENTORLUK TALEPLERİ", "EK 3: MENTORLUK GÖRÜŞMELERİ");
		// More pages than one per program: the header row comes back on each.
		assertThat(lists.split("Girişim Ekip lideri Olgunluk aşaması", -1).length - 1).isGreaterThan(2);
	}

	@Test
	void aProgramWithOnlyOneDateSaysWhichOne() throws IOException {
		assertThat(flat(text(AdminReportPdf.write(AdminReportSamples.full(true, true)))))
				.contains("(başlangıç: 1 Kasım 2026)").doesNotContain("…");
	}

	@Test
	void aLongPeriodChartsItsLastYearAndTheWorkbookKeepsEveryMonth() throws IOException {
		AdminReportContent report = AdminReportSamples.from(LocalDate.parse("2025-06-15"));

		assertThat(flat(text(AdminReportPdf.write(report)))).contains("son 12 ayı", "Ocak 2026 0 0")
				.doesNotContain("Haziran 2025 0 0");
		assertThat(AdminReportFigures.months(report)).hasSize(19)
				.contains(new AdminReportFigures.Month(YearMonth.parse("2026-10"), 4, 3));
	}

	@Test
	void eachEmptySectionSaysSoPlainly() throws IOException {
		String text = flat(text(AdminReportPdf.write(AdminReportSamples.empty())));

		assertThat(text).contains(
				"mentorluk talebi oluşturulmamıştır",
				"planlanmış görüşme bulunmamaktadır",
				"mentor saati hesaplanmamıştır",
				"doldurulmuş değerlendirme formu bulunmamaktadır",
				"yorum yazılmamıştır",
				"yapılmış oturum bulunmamaktadır",
				"teslim tarihi gelen ödev bulunmamaktadır",
				"görev oluşturulmamıştır",
				"kayıtlı girişim bulunmamaktadır",
				"destek alanı belirtilen talep veya gerçekleşen görüşme bulunmamaktadır",
				"mentorlara etiket verilmemiştir",
				"tarih belirtilmemiş")
				.doesNotContain("YÖNETİCİ NOTU");
	}

	@Test
	void aStartupAndItsMeetingInTwoProgramsCountOnceInTheTotals() throws IOException {
		String text = flat(text(AdminReportPdf.write(AdminReportSamples.shared())));

		assertThat(text).contains("toplam 7 girişim", "9 mentorluk görüşmesi", "toplamlarda ise bir kez sayılmıştır",
				"Görüşmeler 4 girişim ile 4 mentor", "Mentorluk talep eden girişimler 6 / 7 (%86)",
				"Gerçekleşti: 5 (%56)", "Sektörlere göre girişimler Donanım 2");
		assertThat(flat(text(AdminReportPdf.write(AdminReportSamples.full(true, true)))))
				.doesNotContain("toplamlarda ise bir kez");
	}

	@Test
	void switchesLeaveOutPerMentorScoresAndComments() throws IOException {
		String text = flat(text(AdminReportPdf.write(AdminReportSamples.full(false, false))));

		assertThat(text).doesNotContain("Puan sayısı", "DEĞERLENDİRME YORUMLARI", "Pazarlama kanalları");
		assertThat(text).contains("4,4 / 5");
	}

	@Test
	void theWorkbookHasASheetPerListAndOmitsWhatTheSwitchesTurnOff() throws IOException {
		Map<String, String> on = unzip(AdminReportWorkbook.write(AdminReportSamples.full(true, true)));
		Map<String, String> off = unzip(AdminReportWorkbook.write(AdminReportSamples.full(false, false)));

		assertThat(on.get("xl/workbook.xml")).contains("name=\"Özet\"", "name=\"Programlar\"", "name=\"Girişimler\"",
				"name=\"Talepler\"", "name=\"Görüşmeler\"", "name=\"Mentorlar\"", "name=\"Puanlar\"",
				"name=\"Ödevler\"", "name=\"Yorumlar\"", "name=\"Konular\"", "name=\"Etiketler\"", "name=\"Aylar\"");
		assertThat(off.get("xl/workbook.xml")).doesNotContain("Yorumlar");
		String mentorsOn = on.get("xl/worksheets/sheet6.xml");
		assertThat(mentorsOn).contains("<t>Ortalama puan</t>", "<t>Oğuz Kılıç</t>", "<c><v>2</v></c><c><v>2</v></c>");
		assertThat(off.get("xl/worksheets/sheet6.xml")).doesNotContain("Ortalama puan");
		assertThat(on.get("xl/worksheets/sheet5.xml")).contains("<t>Onaylanmadı</t>", "<t>13.10.2026 10:00</t>",
				"<t>Hakan Toprak</t></is></c><c t=\"inlineStr\"><is><t>İş Geliştirme, Satış</t>");
	}

	@Test
	void everyStatusModeAndReasonHasItsText() {
		Map<String, Enum<?>[]> values = Map.of(
				"meetingMode", MeetingMode.values(),
				"meetingStatus", MeetingListStatus.values(),
				"cancelReason", MeetingCancelCategory.values(),
				"requestStatus", MentorshipRequestStatus.values(),
				"side", MeetingFeedbackSide.values());

		// A missing key throws, which would refuse the whole report; TextsTest checks that English has the same keys.
		values.forEach((group, all) -> assertThat(all).as(group)
				.allSatisfy(value -> assertThat(AdminReportPdf.t("adminReport." + group + "." + value)).isNotBlank()));
	}

	@Test
	void neitherFileCarriesAnEmailAddress() throws IOException {
		AdminReportContent report = AdminReportSamples.full(true, true);

		assertThat(text(AdminReportPdf.write(report))).doesNotContain("@");
		assertThat(String.join("", unzip(AdminReportWorkbook.write(report)).values())).doesNotContain("@");
	}

	private static String text(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			return new PDFTextStripper().getText(document);
		}
	}

	private static String text(byte[] pdf, int from, int to) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setStartPage(from);
			stripper.setEndPage(to);
			return stripper.getText(document);
		}
	}

	/** Line breaks fall wherever the page width puts them, so the assertions read the text as one line. */
	private static String flat(String text) {
		return text.replaceAll("\\s+", " ");
	}

	private static Map<String, String> unzip(byte[] bytes) throws IOException {
		Map<String, String> parts = new HashMap<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		return parts;
	}
}
