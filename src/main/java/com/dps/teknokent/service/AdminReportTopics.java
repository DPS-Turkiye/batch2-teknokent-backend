package com.dps.teknokent.service;

import java.text.Collator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.entity.Meeting;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.service.AdminReportContent.TopicRow;

/**
 * Mentoring per topic for an official report, two ways: by the support area a request names, and by the labels
 * coordinators give a program's mentors. A topic is matched without regard to case, and shown as first written.
 */
final class AdminReportTopics {

	private static final Locale TURKISH_LOCALE = Locale.forLanguageTag("tr");
	private static final Collator TURKISH = Collator.getInstance(TURKISH_LOCALE);
	private static final String UNSPECIFIED = "";

	private AdminReportTopics() {
	}

	/** A held meeting and the program it counts in. */
	record HeldMeeting(Meeting meeting, UUID programId) {
	}

	/**
	 * Per support area. A meeting takes its request's support area, or {@code areaOf} (the pair's latest accepted
	 * request) when it has none; one with neither falls under a row with no label.
	 */
	static List<TopicRow> byArea(List<MentorshipRequest> requests, List<HeldMeeting> held,
			Function<Meeting, @Nullable String> areaOf, Map<UUID, List<Integer>> ratings, boolean scores) {
		Map<String, Tally> tallies = new LinkedHashMap<>();
		for (MentorshipRequest request : requests) {
			tally(tallies, request.getSupportArea()).request(request);
		}
		for (HeldMeeting item : held) {
			String area = areaOf.apply(item.meeting());
			tally(tallies, area == null ? UNSPECIFIED : area).meeting(item.meeting(), ratings);
		}
		return rows(tallies, scores);
	}

	/**
	 * Per mentor label: a request or meeting counts under every label its mentor has in its program, so a mentor with
	 * two labels counts in both.
	 */
	static List<TopicRow> byLabel(List<MentorshipRequest> requests, List<HeldMeeting> held,
			BiFunction<UUID, UUID, List<String>> labelsOf, Map<UUID, List<Integer>> ratings, boolean scores) {
		Map<String, Tally> tallies = new LinkedHashMap<>();
		for (MentorshipRequest request : requests) {
			labelsOf.apply(request.getProgram().getId(), request.getMentor().getId())
					.forEach(label -> tally(tallies, label).request(request));
		}
		for (HeldMeeting item : held) {
			if (item.meeting().getMentor() != null) {
				labelsOf.apply(item.programId(), item.meeting().getMentor().getId())
						.forEach(label -> tally(tallies, label).meeting(item.meeting(), ratings));
			}
		}
		return rows(tallies, scores);
	}

	private static Tally tally(Map<String, Tally> tallies, String label) {
		String shown = label.trim();
		return tallies.computeIfAbsent(shown.toLowerCase(TURKISH_LOCALE), key -> new Tally(shown));
	}

	/** Most held meetings first, then most requests, then by name; the unlabelled row last. */
	private static List<TopicRow> rows(Map<String, Tally> tallies, boolean scores) {
		return tallies.values().stream()
				.map(tally -> tally.row(scores))
				.sorted(Comparator.comparing((TopicRow row) -> row.label() == null)
						.thenComparing(Comparator.comparingInt(TopicRow::held).reversed())
						.thenComparing(Comparator.comparingInt(TopicRow::requests).reversed())
						.thenComparing(row -> row.label() == null ? "" : row.label(), TURKISH))
				.toList();
	}

	private static final class Tally {

		private final String label;
		private int requests;
		private int accepted;
		private final Set<UUID> meetings = new HashSet<>();
		private final Map<String, Integer> slots = new HashMap<>();
		private final Set<UUID> startups = new HashSet<>();
		private final Set<UUID> mentors = new HashSet<>();
		private final List<Integer> ratings = new ArrayList<>();

		Tally(String label) {
			this.label = label;
		}

		void request(MentorshipRequest request) {
			requests++;
			if (request.getStatus() == MentorshipRequestStatus.ACCEPTED) {
				accepted++;
			}
			startups.add(request.getOrganization().getId());
		}

		void meeting(Meeting meeting, Map<UUID, List<Integer>> ratingsByMeeting) {
			if (!meetings.add(meeting.getId())) {
				return;
			}
			startups.add(meeting.getOrganization().getId());
			UUID mentorId = meeting.getMentor() == null ? null : meeting.getMentor().getId();
			if (mentorId != null) {
				mentors.add(mentorId);
			}
			// A group session is one row per team at the same start; its mentor gave it once.
			Instant start = meeting.getScheduledAt();
			int minutes = meeting.getDurationMinutes() == null ? 0 : meeting.getDurationMinutes();
			slots.merge((mentorId == null ? meeting.getId() : mentorId) + "@" + start, minutes, Math::max);
			ratings.addAll(ratingsByMeeting.getOrDefault(meeting.getId(), List.of()));
		}

		TopicRow row(boolean scores) {
			List<Integer> shownRatings = scores ? ratings : List.of();
			Double average = shownRatings.isEmpty()
					? null
					: Math.round(shownRatings.stream().mapToInt(Integer::intValue).average().orElse(0) * 10) / 10.0;
			return new TopicRow(label.isEmpty() ? null : label, requests, accepted, meetings.size(),
					slots.values().stream().mapToInt(Integer::intValue).sum(), startups.size(), mentors.size(),
					average, shownRatings.size());
		}
	}
}
