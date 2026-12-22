package com.dps.teknokent.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes a table as CSV or as a minimal XLSX, without a spreadsheet library. Shared by the report exports. */
public final class TableExport {

	private TableExport() {
	}

	/** CSV with a BOM, so Excel opens the Turkish letters as UTF-8. */
	public static byte[] csv(List<String> headers, List<List<Object>> rows) {
		StringBuilder out = new StringBuilder("﻿");
		appendCsvLine(out, headers);
		rows.forEach(row -> appendCsvLine(out, row));
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static void appendCsvLine(StringBuilder out, List<?> cells) {
		for (int i = 0; i < cells.size(); i++) {
			if (i > 0) {
				out.append(',');
			}
			Object cell = cells.get(i);
			out.append(cell instanceof BigDecimal number ? number.toPlainString() : csvText(String.valueOf(cell)));
		}
		out.append("\r\n");
	}

	/** Quotes when needed, and keeps a name like "=1+1" from running as a formula when Excel opens the file. */
	private static String csvText(String value) {
		String safe = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
		if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
			return "\"" + safe.replace("\"", "\"\"") + "\"";
		}
		return safe;
	}

	/** One sheet of a workbook: its tab name, header row and rows. */
	public record Sheet(String name, List<String> headers, List<List<Object>> rows) {
	}

	/** A one-sheet workbook; numbers stay numbers, everything else is inline text. */
	public static byte[] xlsx(String sheetName, List<String> headers, List<List<Object>> rows) {
		return xlsx(List.of(new Sheet(sheetName, headers, rows)));
	}

	/**
	 * A workbook with these sheets, in order. The header row is bold and stays in view when scrolling, and each
	 * column is as wide as its longest cell (within limits).
	 */
	public static byte[] xlsx(List<Sheet> sheets) {
		StringBuilder types = new StringBuilder(
				"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
						+ "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
						+ "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
						+ "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
						+ "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
						+ "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
		StringBuilder workbook = new StringBuilder(
				"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
						+ "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
						+ "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
		StringBuilder rels = new StringBuilder(
				"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
						+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
		for (int i = 1; i <= sheets.size(); i++) {
			types.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
					.append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
			workbook.append("<sheet name=\"").append(xml(sheetName(sheets.get(i - 1).name()))).append("\" sheetId=\"")
					.append(i).append("\" r:id=\"rId").append(i).append("\"/>");
			rels.append("<Relationship Id=\"rId").append(i)
					.append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
					.append(i).append(".xml\"/>");
		}
		rels.append("<Relationship Id=\"rId").append(sheets.size() + 1)
				.append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");

		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
			entry(zip, "[Content_Types].xml", types.append("</Types>").toString());
			entry(zip, "_rels/.rels",
					"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
							+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
							+ "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
							+ "</Relationships>");
			entry(zip, "xl/workbook.xml", workbook.append("</sheets></workbook>").toString());
			entry(zip, "xl/_rels/workbook.xml.rels", rels.append("</Relationships>").toString());
			entry(zip, "xl/styles.xml",
					"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
							+ "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
							+ "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
							+ "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
							+ "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>"
							+ "<fill><patternFill patternType=\"gray125\"/></fill></fills>"
							+ "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
							+ "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
							+ "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
							+ "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
							+ "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
							+ "</styleSheet>");
			for (int i = 1; i <= sheets.size(); i++) {
				entry(zip, "xl/worksheets/sheet" + i + ".xml", worksheet(sheets.get(i - 1)));
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return bytes.toByteArray();
	}

	private static String worksheet(Sheet sheet) {
		StringBuilder out = new StringBuilder(
				"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
						+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
						+ "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" state=\"frozen\"/>"
						+ "</sheetView></sheetViews><cols>");
		for (int column = 0; column < sheet.headers().size(); column++) {
			int widest = sheet.headers().get(column).length();
			for (List<Object> row : sheet.rows()) {
				if (column < row.size()) {
					widest = Math.max(widest, String.valueOf(row.get(column)).length());
				}
			}
			out.append("<col min=\"").append(column + 1).append("\" max=\"").append(column + 1)
					.append("\" width=\"").append(Math.clamp(widest + 2, 8, 60)).append("\" customWidth=\"1\"/>");
		}
		out.append("</cols><sheetData>");
		appendXlsxRow(out, sheet.headers(), true);
		sheet.rows().forEach(row -> appendXlsxRow(out, row, false));
		return out.append("</sheetData></worksheet>").toString();
	}

	/** Excel refuses a tab name over 31 characters or with any of {@code : \\ / ? * [ ]}. */
	private static String sheetName(String name) {
		String safe = name.replaceAll("[:\\\\/?*\\[\\]]", " ");
		return safe.length() > 31 ? safe.substring(0, 31) : safe;
	}

	private static void appendXlsxRow(StringBuilder sheet, List<?> cells, boolean header) {
		sheet.append("<row>");
		String style = header ? " s=\"1\"" : "";
		for (Object cell : cells) {
			if (cell instanceof Number number) {
				String value = number instanceof BigDecimal decimal ? decimal.toPlainString() : number.toString();
				sheet.append("<c").append(style).append("><v>").append(value).append("</v></c>");
			} else {
				sheet.append("<c").append(style).append(" t=\"inlineStr\"><is><t>").append(xml(String.valueOf(cell)))
						.append("</t></is></c>");
			}
		}
		sheet.append("</row>");
	}

	private static String xml(String value) {
		StringBuilder out = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
			case '&' -> out.append("&amp;");
			case '<' -> out.append("&lt;");
			case '>' -> out.append("&gt;");
			case '"' -> out.append("&quot;");
			default -> {
				// XML 1.0 has no place for these, and one makes the whole file unreadable.
				if ((c >= 0x20 && c != '\uFFFE' && c != '\uFFFF') || c == '\t' || c == '\n' || c == '\r') {
					out.append(c);
				}
			}
			}
		}
		return out.toString();
	}

	private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}
}
