package com.dps.teknokent.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;
import org.springframework.web.util.HtmlUtils;

/** The formatted text of an email-center mail: what may be in it, and its plain-text twin. */
public final class EmailHtml {

	private static final PolicyFactory POLICY = new HtmlPolicyBuilder()
			.allowElements("p", "br", "strong", "b", "em", "i", "u", "ul", "ol", "li", "h2", "h3", "a")
			.allowAttributes("href").onElements("a")
			.allowUrlProtocols("https", "mailto")
			.toFactory();

	private static final Pattern LINK = Pattern.compile("<a\\b[^>]*href=\"([^\"]*)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
	private static final Pattern LINE_END = Pattern.compile("<br\\s*/?>|</(p|li|h2|h3|ul|ol)>");
	private static final Pattern ITEM = Pattern.compile("<li>");
	private static final Pattern TAG = Pattern.compile("<[^>]*>");
	private static final Pattern BLANK_LINES = Pattern.compile("\n{3,}");

	private EmailHtml() {
	}

	public static String sanitize(String html) {
		return POLICY.sanitize(html);
	}

	/** {@code sanitized} must come from {@link #sanitize}. A link keeps its address after its text. */
	public static String toText(String sanitized) {
		String text = LINK.matcher(sanitized).replaceAll(match -> {
			String href = match.group(1);
			String label = match.group(2);
			return Matcher.quoteReplacement(
					href.equals(label) ? label : label + " (" + href + ")");
		});
		text = ITEM.matcher(text).replaceAll("- ");
		text = LINE_END.matcher(text).replaceAll("\n");
		text = TAG.matcher(text).replaceAll("");
		text = HtmlUtils.htmlUnescape(text);
		return BLANK_LINES.matcher(text).replaceAll("\n\n").strip();
	}

	/** One line of {@code text} as it may stand in HTML. */
	public static String escape(String text) {
		return HtmlUtils.htmlEscape(text, "UTF-8");
	}

	/**
	 * A plain-text mail as HTML: each line escaped, and the line that is exactly {@code url} turned into a button
	 * reading {@code label}. The text part keeps the address, for mail programs that show no HTML.
	 */
	public static String textWithButton(String text, String url, String label) {
		StringBuilder html = new StringBuilder();
		for (String paragraph : text.strip().split("\n{2,}")) {
			html.append("<p style=\"margin:0 0 16px;font:14px/1.5 Arial,sans-serif;color:#22262b\">");
			String[] lines = paragraph.split("\n");
			for (int index = 0; index < lines.length; index++) {
				if (index > 0) {
					html.append("<br>");
				}
				html.append(lines[index].strip().equals(url) ? button(url, label) : escape(lines[index]));
			}
			html.append("</p>");
		}
		return html.toString();
	}

	private static String button(String url, String label) {
		return "<a href=\"" + escape(url) + "\" style=\"display:inline-block;margin-top:8px;padding:10px 18px;"
				+ "border-radius:8px;background:#26a4ff;color:#ffffff;font-weight:bold;text-decoration:none\">"
				+ escape(label) + "</a>";
	}
}
