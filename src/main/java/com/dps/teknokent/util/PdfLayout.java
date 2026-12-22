package com.dps.teknokent.util;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.jspecify.annotations.Nullable;

/**
 * A small writer for text documents on A4 with PDFBox: a title, headings, wrapped paragraphs, bullet lists and tables
 * that break across pages, with page numbers in the footer. It embeds Noto Sans (SIL Open Font License, bundled under
 * {@code fonts/}) because the standard PDF fonts have no Turkish letters.
 *
 * <p>Paragraphs and bullets may bold a stretch between {@code **} marks; {@link #literal} keeps a value from
 * outside (a name, a note) from opening one. A character the font lacks prints as {@code ?}, but an emoji is
 * left out.
 */
public final class PdfLayout {

	private static final PDRectangle PAGE = PDRectangle.A4;
	private static final float MARGIN = 56;
	private static final float CONTENT_WIDTH = PAGE.getWidth() - 2 * MARGIN;
	private static final float TITLE = 20;
	private static final float HEADING = 13;
	private static final float BODY = 10.5f;
	private static final float SMALL = 9;
	private static final float LEADING = 1.4f;
	private static final float CELL_PAD = 4;
	private static final float BULLET_INDENT = 14;
	private static final Locale TURKISH = Locale.forLanguageTag("tr");
	private static final Color TEXT = new Color(0x1F, 0x23, 0x28);
	private static final Color MUTED = new Color(0x5B, 0x63, 0x6E);
	private static final Color ACCENT = new Color(0x2B, 0x59, 0xC3);
	private static final Color ACCENT_LIGHT = new Color(0xA9, 0xBF, 0xEE);
	private static final Color RULE = new Color(0xD5, 0xD9, 0xE0);
	private static final Color HEADER_FILL = new Color(0xF1, 0xF3, 0xF6);

	private final PDDocument document = new PDDocument();
	private final PDType0Font regular;
	private final PDType0Font bold;
	private final Map<Integer, Boolean> printable = new HashMap<>();
	private @Nullable PDPageContentStream content;
	private float y;

	/** {@code joined}: written straight after the word before it, without a space ("**Ad**:"). */
	private record Word(String text, boolean bold, boolean joined) {

		Word(String text, boolean bold) {
			this(text, bold, false);
		}
	}

	/** One set of bars in a chart; the name goes in the legend when there is more than one set. */
	public record Series(String name, List<Integer> values) {
	}

	public PdfLayout(String title) {
		regular = font("/fonts/NotoSans-Regular.ttf");
		bold = font("/fonts/NotoSans-Bold.ttf");
		PDDocumentInformation info = new PDDocumentInformation();
		info.setTitle(title);
		document.setDocumentInformation(info);
		newPage();
	}

	/** The value with every {@code **} taken out, for putting into a paragraph that may bold. */
	public static String literal(@Nullable String value) {
		return value == null ? "" : value.replace("**", "*");
	}

	public void title(String text, List<String> subtitles) {
		lines(wrap(words(text, true), CONTENT_WIDTH, TITLE), MARGIN, TITLE, TEXT);
		y -= 4;
		line(MARGIN, y, PAGE.getWidth() - MARGIN, y, ACCENT, 1.2f);
		y -= 12;
		for (String subtitle : subtitles) {
			lines(wrap(plainWords(subtitle, false), CONTENT_WIDTH, BODY), MARGIN, BODY, MUTED);
		}
		y -= 8;
	}

	/** What follows starts on a new page. */
	public void pageBreak() {
		newPage();
	}

	public void heading(String text) {
		// A heading never sits alone at the foot of a page.
		ensure(HEADING * LEADING + 3 * BODY * LEADING + 10);
		y -= 10;
		lines(wrap(plainWords(text.toUpperCase(TURKISH), true), CONTENT_WIDTH, HEADING), MARGIN, HEADING, TEXT);
		y -= 4;
	}

	public void paragraph(String text) {
		for (String part : text.split("\n", -1)) {
			lines(wrap(words(part, false), CONTENT_WIDTH, BODY), MARGIN, BODY, TEXT);
		}
		y -= 6;
	}

	/** A paragraph printed as written: no bold marks. */
	public void plainParagraph(String text) {
		for (String part : text.split("\n", -1)) {
			lines(wrap(plainWords(part, false), CONTENT_WIDTH, BODY), MARGIN, BODY, TEXT);
		}
		y -= 6;
	}

	public void bullets(List<String> items) {
		for (String item : items) {
			List<List<Word>> wrapped = wrap(words(item, false), CONTENT_WIDTH - BULLET_INDENT, BODY);
			ensure(BODY * LEADING);
			text(MARGIN + 3, y - BODY, "•", regular, BODY, TEXT);
			lines(wrapped, MARGIN + BULLET_INDENT, BODY, TEXT);
		}
		y -= 6;
	}

	public void subheading(String text) {
		ensure(BODY * LEADING + 3 * BODY * LEADING + 6);
		y -= 4;
		lines(wrap(plainWords(text, true), CONTENT_WIDTH, BODY), MARGIN, BODY, TEXT);
		y -= 2;
	}

	/**
	 * A horizontal bar chart, one bar per label and series (two at most), longest bar for the largest value, with the
	 * value printed at the end of each bar and a caption under it. Two series get a legend above.
	 */
	public void barChart(List<String> labels, List<Series> series, String caption) {
		float labelWidth = CONTENT_WIDTH * 0.34f;
		float valueRoom = 28;
		float barRoom = CONTENT_WIDTH - labelWidth - valueRoom;
		float barHeight = SMALL * LEADING + (series.size() > 1 ? 0 : 6);
		float rowHeight = barHeight * series.size() + (series.size() > 1 ? 5 : 0);
		int largest = series.stream().flatMap(one -> one.values().stream()).mapToInt(Integer::intValue).max().orElse(0);
		ensure(Math.min(labels.size(), 4) * rowHeight + 2 * SMALL * LEADING);
		if (series.size() > 1) {
			legend(series);
		}
		for (int i = 0; i < labels.size(); i++) {
			ensure(rowHeight);
			List<Word> label = wrap(plainWords(labels.get(i), false), labelWidth - CELL_PAD, SMALL).get(0);
			writeLine(MARGIN, y - barHeight + (barHeight - SMALL) / 2 + 2, label, SMALL, TEXT);
			for (int s = 0; s < series.size(); s++) {
				int value = series.get(s).values().get(i);
				float bar = largest == 0 ? 0 : barRoom * value / largest;
				float thickness = SMALL * LEADING - 2;
				float bottom = y - barHeight + (barHeight - thickness) / 2;
				fill(MARGIN + labelWidth, bottom, Math.max(bar, 1), thickness, s == 0 ? ACCENT : ACCENT_LIGHT);
				text(MARGIN + labelWidth + bar + 4, bottom + 2, Integer.toString(value), regular, SMALL, MUTED);
				y -= barHeight;
			}
			y -= rowHeight - barHeight * series.size();
		}
		y -= 2;
		lines(wrap(plainWords(caption, false), CONTENT_WIDTH, SMALL), MARGIN, SMALL, MUTED);
		y -= 8;
	}

	private void legend(List<Series> series) {
		float x = MARGIN;
		for (int s = 0; s < series.size(); s++) {
			String name = clean(series.get(s).name());
			fill(x, y - SMALL, SMALL - 1, SMALL - 1, s == 0 ? ACCENT : ACCENT_LIGHT);
			text(x + SMALL + 3, y - SMALL, name, regular, SMALL, MUTED);
			x += SMALL + 3 + stringWidth(name, regular, SMALL) + 16;
		}
		y -= SMALL * LEADING + 4;
	}

	/**
	 * A table at full width; {@code weights} share the width out between the columns, and a column marked in
	 * {@code numeric} aligns right. The header row repeats on each page the table runs onto.
	 */
	public void table(List<String> headers, List<List<String>> rows, float[] weights, boolean[] numeric) {
		float total = 0;
		for (float weight : weights) {
			total += weight;
		}
		float[] widths = new float[weights.length];
		for (int i = 0; i < weights.length; i++) {
			widths[i] = CONTENT_WIDTH * weights[i] / total;
		}
		fitWidestWords(widths, headers, rows);
		ensure(rowHeight(headers, widths, true) + (rows.isEmpty() ? 0 : rowHeight(rows.get(0), widths, false)));
		row(headers, widths, numeric, true);
		for (List<String> row : rows) {
			if (y - rowHeight(row, widths, false) < MARGIN) {
				newPage();
				row(headers, widths, numeric, true);
			}
			row(row, widths, numeric, false);
		}
		y -= 12;
	}

	public byte[] toBytes() {
		try {
			closeContent();
			int pages = document.getNumberOfPages();
			for (int i = 0; i < pages; i++) {
				try (PDPageContentStream footer = new PDPageContentStream(document, document.getPage(i),
						PDPageContentStream.AppendMode.APPEND, true)) {
					String label = (i + 1) + " / " + pages;
					footer.beginText();
					footer.setFont(regular, SMALL);
					footer.setNonStrokingColor(MUTED);
					footer.newLineAtOffset(PAGE.getWidth() - MARGIN - stringWidth(label, regular, SMALL), MARGIN / 2);
					footer.showText(label);
					footer.endText();
				}
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			document.close();
			return out.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Widens a column too narrow for its longest word (a header like "Değerlendirme" would otherwise be cut) and takes
	 * the room from the columns that have some to spare. Columns stay as they are when the words cannot all fit.
	 */
	private void fitWidestWords(float[] widths, List<String> headers, List<List<String>> rows) {
		float[] needed = new float[widths.length];
		for (int i = 0; i < widths.length; i++) {
			needed[i] = widestWord(i < headers.size() ? headers.get(i) : "", true) + 2 * CELL_PAD;
			for (List<String> row : rows) {
				needed[i] = Math.max(needed[i], widestWord(i < row.size() ? row.get(i) : "", false) + 2 * CELL_PAD);
			}
		}
		float shortBy = 0;
		float spare = 0;
		for (int i = 0; i < widths.length; i++) {
			shortBy += Math.max(0, needed[i] - widths[i]);
			spare += Math.max(0, widths[i] - needed[i]);
		}
		if (shortBy == 0 || shortBy > spare) {
			return;
		}
		float share = shortBy / spare;
		for (int i = 0; i < widths.length; i++) {
			widths[i] = widths[i] < needed[i] ? needed[i] : widths[i] - (widths[i] - needed[i]) * share;
		}
	}

	private float widestWord(String text, boolean isBold) {
		float widest = 0;
		for (Word word : plainWords(text, isBold)) {
			widest = Math.max(widest, stringWidth(word.text(), isBold ? bold : regular, SMALL));
		}
		return widest;
	}

	private void row(List<String> cells, float[] widths, boolean[] numeric, boolean header) {
		float height = rowHeight(cells, widths, header);
		if (header) {
			fill(MARGIN, y - height, CONTENT_WIDTH, height, HEADER_FILL);
		}
		float x = MARGIN;
		for (int i = 0; i < widths.length; i++) {
			String cell = i < cells.size() ? cells.get(i) : "";
			float lineY = y - CELL_PAD - SMALL;
			for (List<Word> line : wrap(plainWords(cell, header), widths[i] - 2 * CELL_PAD, SMALL)) {
				float left = i < numeric.length && numeric[i]
						? x + widths[i] - CELL_PAD - width(line, SMALL)
						: x + CELL_PAD;
				writeLine(left, lineY, line, SMALL, header ? MUTED : TEXT);
				lineY -= SMALL * LEADING;
			}
			x += widths[i];
		}
		y -= height;
		line(MARGIN, y, PAGE.getWidth() - MARGIN, y, RULE, 0.5f);
	}

	private float rowHeight(List<String> cells, float[] widths, boolean header) {
		int most = 1;
		for (int i = 0; i < widths.length; i++) {
			String cell = i < cells.size() ? cells.get(i) : "";
			most = Math.max(most, wrap(plainWords(cell, header), widths[i] - 2 * CELL_PAD, SMALL).size());
		}
		return most * SMALL * LEADING + 2 * CELL_PAD;
	}

	private void lines(List<List<Word>> wrapped, float left, float size, Color color) {
		for (List<Word> row : wrapped) {
			ensure(size * LEADING);
			writeLine(left, y - size, row, size, color);
			y -= size * LEADING;
		}
	}

	private void writeLine(float left, float baseline, List<Word> row, float size, Color color) {
		float x = left;
		float space = spaceWidth(size);
		for (int i = 0; i < row.size(); i++) {
			Word word = row.get(i);
			if (i > 0 && !word.joined()) {
				x += space;
			}
			PDType0Font font = word.bold() ? bold : regular;
			text(x, baseline, word.text(), font, size, color);
			x += stringWidth(word.text(), font, size);
		}
	}

	/** The words of a text that bolds between {@code **} marks. The font has no newline, so one reads as a space. */
	private List<Word> words(String text, boolean allBold) {
		List<Word> words = new ArrayList<>();
		// Cleaned after the split: "*🚀*" loses its emoji, and must not become a bold mark then.
		String[] parts = Arrays.stream(text.split("\\*\\*", -1)).map(part -> clean(part).replace('\n', ' '))
				.toArray(String[]::new);
		for (int i = 0; i < parts.length; i++) {
			int first = words.size();
			addWords(words, parts[i], allBold || i % 2 == 1);
			boolean touchesPrevious = i > 0 && !parts[i].startsWith(" ") && !parts[i - 1].endsWith(" ");
			if (touchesPrevious && first > 0 && words.size() > first) {
				Word word = words.get(first);
				words.set(first, new Word(word.text(), word.bold(), true));
			}
		}
		return words;
	}

	private List<Word> plainWords(String text, boolean allBold) {
		List<Word> words = new ArrayList<>();
		addWords(words, clean(text).replace('\n', ' '), allBold);
		return words;
	}

	private static void addWords(List<Word> words, String text, boolean isBold) {
		for (String word : text.split(" ")) {
			if (!word.isEmpty()) {
				words.add(new Word(word, isBold));
			}
		}
	}

	/** Greedy line breaking; a word wider than the line is cut where it must be. */
	private List<List<Word>> wrap(List<Word> words, float maxWidth, float size) {
		List<List<Word>> lines = new ArrayList<>();
		List<Word> current = new ArrayList<>();
		float currentWidth = 0;
		float space = spaceWidth(size);
		for (Word original : words) {
			for (Word word : split(original, maxWidth, size)) {
				float wordWidth = stringWidth(word.text(), word.bold() ? bold : regular, size);
				float needed = current.isEmpty() ? wordWidth
						: currentWidth + (word.joined() ? 0 : space) + wordWidth;
				if (needed > maxWidth && !current.isEmpty()) {
					lines.add(current);
					current = new ArrayList<>();
					needed = wordWidth;
				}
				current.add(word);
				currentWidth = needed;
			}
		}
		if (!current.isEmpty() || lines.isEmpty()) {
			lines.add(current);
		}
		return lines;
	}

	private List<Word> split(Word word, float maxWidth, float size) {
		PDType0Font font = word.bold() ? bold : regular;
		if (stringWidth(word.text(), font, size) <= maxWidth) {
			return List.of(word);
		}
		List<Word> pieces = new ArrayList<>();
		StringBuilder piece = new StringBuilder();
		word.text().codePoints().forEach(codePoint -> {
			if (piece.length() > 0
					&& stringWidth(piece + Character.toString(codePoint), font, size) > maxWidth) {
				pieces.add(new Word(piece.toString(), word.bold()));
				piece.setLength(0);
			}
			piece.appendCodePoint(codePoint);
		});
		pieces.add(new Word(piece.toString(), word.bold()));
		return pieces;
	}

	private float width(List<Word> line, float size) {
		float total = 0;
		for (int i = 0; i < line.size(); i++) {
			Word word = line.get(i);
			total += stringWidth(word.text(), word.bold() ? bold : regular, size)
					+ (i > 0 && !word.joined() ? spaceWidth(size) : 0);
		}
		return total;
	}

	/**
	 * Tabs and other blanks become spaces. A character missing from the font becomes {@code ?}; an emoji is left out.
	 */
	private String clean(String text) {
		StringBuilder out = new StringBuilder(text.length());
		text.codePoints().forEach(codePoint -> {
			if (codePoint == '\n') {
				out.append('\n');
			} else if (Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)) {
				out.append(' ');
			} else if (printable.computeIfAbsent(codePoint, this::inFont)) {
				out.appendCodePoint(codePoint);
			} else if (!Character.isEmoji(codePoint) && !Character.isEmojiComponent(codePoint)) {
				out.append('?');
			}
		});
		return out.toString();
	}

	private boolean inFont(int codePoint) {
		try {
			regular.encode(Character.toString(codePoint));
			bold.encode(Character.toString(codePoint));
			return true;
		} catch (IOException | IllegalArgumentException missing) {
			return false;
		}
	}

	private float spaceWidth(float size) {
		return stringWidth(" ", regular, size);
	}

	private static float stringWidth(String text, PDType0Font font, float size) {
		try {
			return font.getStringWidth(text) / 1000 * size;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void ensure(float height) {
		if (y - height < MARGIN) {
			newPage();
		}
	}

	private void newPage() {
		try {
			closeContent();
			PDPage page = new PDPage(PAGE);
			document.addPage(page);
			content = new PDPageContentStream(document, page);
			y = PAGE.getHeight() - MARGIN;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void closeContent() throws IOException {
		if (content != null) {
			content.close();
			content = null;
		}
	}

	private PDPageContentStream stream() {
		if (content == null) {
			throw new IllegalStateException("The document is already written.");
		}
		return content;
	}

	private void text(float x, float baseline, String text, PDType0Font font, float size, Color color) {
		try {
			PDPageContentStream stream = stream();
			stream.beginText();
			stream.setFont(font, size);
			stream.setNonStrokingColor(color);
			stream.newLineAtOffset(x, baseline);
			stream.showText(text);
			stream.endText();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void line(float x1, float y1, float x2, float y2, Color color, float lineWidth) {
		try {
			PDPageContentStream stream = stream();
			stream.setStrokingColor(color);
			stream.setLineWidth(lineWidth);
			stream.moveTo(x1, y1);
			stream.lineTo(x2, y2);
			stream.stroke();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void fill(float x, float bottom, float w, float h, Color color) {
		try {
			PDPageContentStream stream = stream();
			stream.setNonStrokingColor(color);
			stream.addRect(x, bottom, w, h);
			stream.fill();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private PDType0Font font(String path) {
		try (InputStream in = PdfLayout.class.getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Missing bundled font " + path);
			}
			return PDType0Font.load(document, in);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
