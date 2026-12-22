package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

class TableExportTest {

	@Test
	void writesASheetEachWithNumbersAsNumbersAndTextAsText() throws IOException {
		Map<String, String> parts = unzip(TableExport.xlsx(List.of(
				new TableExport.Sheet("Bir", List.of("Ad", "Sayı"),
						List.of(List.of("=1+1" + (char) 0xFFFE + (char) 0xFFFF + (char) 1 + " <b>", 3),
								List.of("Ekip", new BigDecimal("0.75")))),
				new TableExport.Sheet("İki: çok/uzun [bir] sayfa adı, otuz bir harften", List.of("Not"), List.of()))));

		assertThat(parts.get("xl/workbook.xml")).contains("name=\"Bir\"", "name=\"İki  çok uzun  bir  sayfa adı, \"");
		assertThat(parts.get("xl/worksheets/sheet1.xml")).contains(
				"<is><t>=1+1 &lt;b&gt;</t></is></c><c><v>3</v></c>", "<c><v>0.75</v></c>", "state=\"frozen\"")
				.doesNotContain("<f>");
		assertThat(parts.get("xl/worksheets/sheet2.xml")).contains("<t>Not</t>");
		assertThat(parts.get("[Content_Types].xml")).contains("/xl/worksheets/sheet2.xml");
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
