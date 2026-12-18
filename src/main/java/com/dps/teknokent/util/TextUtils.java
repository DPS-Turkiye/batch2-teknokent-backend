package com.dps.teknokent.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.lang.Contract;

public final class TextUtils {

	private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\p{Cc}&&[^\\s]]");
	private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
	// Line breaks, control and bidi-override characters as well as spaces.
	private static final Pattern LINE_SPACING = Pattern
			.compile("[\\s\\p{Cntrl}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]+");

	private TextUtils() {
	}

	/**
	 * A short name as typed into a form, cleaned for storing and comparing: invisible characters dropped, any run of
	 * spaces one space, no space at either end. Empty when nothing visible is left.
	 */
	public static String cleanName(String raw) {
		return SPACES.matcher(INVISIBLE.matcher(raw).replaceAll("")).replaceAll(" ").strip();
	}

	// Mutable on purpose: assigned to @ElementCollection fields, and Hibernate's
	// clear() on merge throws on an immutable list.
	public static List<String> normalizedList(@Nullable List<String> values) {
		return values == null ? new ArrayList<>()
				: values.stream()
						.map(TextUtils::normalizeOptional)
						.filter(Objects::nonNull)
						.distinct()
						.collect(Collectors.toCollection(ArrayList::new));
	}

	@Contract("null -> null; !null -> !null")
	public static @Nullable String trim(@Nullable String value) {
		return value == null ? null : value.trim();
	}

	/**
	 * Text typed by one person that goes into another's notification or mail, on one line: it may not lay out lines
	 * of its own there. Any run of spaces, line breaks and control characters is one space; no space at either end.
	 */
	@Contract("null -> null; !null -> !null")
	public static @Nullable String oneLine(@Nullable String value) {
		return value == null ? null : LINE_SPACING.matcher(value).replaceAll(" ").strip();
	}

	public static String nullToEmpty(@Nullable String value) {
		return value == null ? "" : value;
	}

	public static @Nullable String normalizeOptional(@Nullable String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	/** Up to two uppercase letters for a mentor avatar; mentor_profile.initials is VARCHAR(8). */
	public static String initials(@Nullable String fullName) {
		if (fullName == null || fullName.isBlank()) {
			return "?";
		}
		StringBuilder builder = new StringBuilder();
		for (String part : fullName.trim().split("\\s+")) {
			if (!part.isBlank() && builder.length() < 2) {
				builder.append(Character.toUpperCase(part.charAt(0)));
			}
		}
		return builder.isEmpty() ? "?" : builder.toString();
	}

	/**
	 * Invite codes are generated from an uppercase alphabet and looked up with an
	 * exact match, so a code typed in lowercase — or mangled by a phone keyboard's
	 * auto-capitalisation — has to be folded first. Locale.ROOT because Turkish
	 * would turn "i" into "İ".
	 */
	public static String normalizeInviteCode(@Nullable String value) {
		return nullToEmpty(trim(value)).toUpperCase(Locale.ROOT);
	}

	public static String normalizeForComparison(@Nullable String value) {
		return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
	}
}
