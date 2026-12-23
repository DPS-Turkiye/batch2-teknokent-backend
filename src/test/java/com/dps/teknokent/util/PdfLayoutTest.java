package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.stream.IntStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class PdfLayoutTest {

	@Test
	void repeatsATablesHeaderOnEveryPageAndNumbersThePages() throws IOException {
		PdfLayout pdf = new PdfLayout("Deneme");
		pdf.table(List.of("Girişim", "Sayı"),
				IntStream.range(0, 90).mapToObj(i -> List.of("Ekip " + i, String.valueOf(i))).toList(),
				new float[] { 3, 1 }, new boolean[] { false, true });

		try (PDDocument document = Loader.loadPDF(pdf.toBytes())) {
			assertThat(document.getNumberOfPages()).isGreaterThan(2);
			for (int page = 1; page <= document.getNumberOfPages(); page++) {
				assertThat(text(document, page)).startsWith("Girişim Sayı")
						.contains(page + " / " + document.getNumberOfPages());
			}
			assertThat(text(document, document.getNumberOfPages())).contains("Ekip 89");
		}
	}

	@Test
	void leavesOutAnEmojiMarksALetterTheFontLacksAndKeepsBoldMarksInAValueHarmless() throws IOException {
		PdfLayout pdf = new PdfLayout("Deneme");
		pdf.paragraph("**" + PdfLayout.literal("Ad **gizli**") + "**: şğıİ 語 🚀👍🏽❤️\tson");

		try (PDDocument document = Loader.loadPDF(pdf.toBytes())) {
			assertThat(text(document, 1)).contains("Ad *gizli*: şğıİ ? son").doesNotContain("??");
		}
		assertThat(PdfLayout.literal(null)).isEmpty();
	}

	@Test
	void keepsAMarkForASymbolTheFontLacksAndAnEmojiBetweenAsterisksDoesNotTurnBoldOn() throws IOException {
		PdfLayout pdf = new PdfLayout("Deneme");
		pdf.paragraph("**Yorum:** " + PdfLayout.literal("≥ 5 görüşme, A→B, *🚀* sonrası"));

		try (PDDocument document = Loader.loadPDF(pdf.toBytes())) {
			assertThat(text(document, 1)).contains("Yorum: ? 5 görüşme, A?B, ** sonrası");
		}
	}

	@Test
	void cutsAWordWiderThanItsColumnInsteadOfRunningOver() throws IOException {
		String word = "x".repeat(300);
		PdfLayout pdf = new PdfLayout("Deneme");
		pdf.table(List.of("A", "B"), List.of(List.of(word, "son")), new float[] { 1, 1 },
				new boolean[] { false, false });

		try (PDDocument document = Loader.loadPDF(pdf.toBytes())) {
			String text = text(document, 1);
			assertThat(text).doesNotContain(word).contains("son");
			assertThat(text.chars().filter(c -> c == 'x').count()).isEqualTo(300);
		}
	}

	@Test
	void namesTheSeriesOfAChartWithTwo() throws IOException {
		PdfLayout pdf = new PdfLayout("Deneme");
		pdf.barChart(List.of("Ekim", "Kasım"), List.of(new PdfLayout.Series("Talep", List.of(4, 0)),
				new PdfLayout.Series("Görüşme", List.of(2, 7))), "Aylık");

		try (PDDocument document = Loader.loadPDF(pdf.toBytes())) {
			assertThat(text(document, 1)).contains("Talep", "Görüşme", "Ekim", "Kasım", "4", "7", "Aylık");
		}
	}

	private static String text(PDDocument document, int page) throws IOException {
		PDFTextStripper stripper = new PDFTextStripper();
		stripper.setStartPage(page);
		stripper.setEndPage(page);
		return stripper.getText(document);
	}
}
