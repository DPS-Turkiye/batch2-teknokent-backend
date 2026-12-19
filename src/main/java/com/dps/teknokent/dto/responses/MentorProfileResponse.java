package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MeetingFrequency;
import com.dps.teknokent.domain.MentorLanguage;
import com.dps.teknokent.domain.MentorRequestBlock;
import com.dps.teknokent.domain.PrepFileRequirement;
import com.dps.teknokent.entity.MentorProfile;
import com.dps.teknokent.util.TextUtils;

/**
 * A mentor's profile.
 *
 * @param email for the mentor, admins and the coordinators of the mentor's programs; null for other mentors and
 *              mentees (see {@code MentorEmailAccess})
 */
public record MentorProfileResponse(
		UUID id,
		String fullName,
		@Nullable String email,
		String initials,
		String professionalTitle,
		String company,
		String availabilityLabel,
		String responseTimeLabel,
		String meetingMode,
		String communicationPreference,
		String mentoringStyle,
		String fitLabel,
		String experienceLevel,
		String sectorExperience,
		String startupStages,
		List<String> specialties,
		List<String> recommendationReasons,
		List<MentorEvidenceResponse> recommendationEvidence,
		@Nullable Integer menteeCapacity,
		String about,
		int defaultMeetingDurationMinutes,
		int meetingBufferMinutes,
		@Nullable MeetingFrequency meetingFrequency,
		@Nullable PrepFileRequirement prepFileRequirement,
		List<MentorLanguage> languages,
		long activeMenteeCount,
		long completedMentorshipCount,
		List<String> programNames,
		List<MentorProgramResponse> programs,
		List<MentorExperienceResponse> experiences,
		List<String> offerings,
		@Nullable StudentProfileResponse studentProfile,
		List<MentorEducationResponse> educations,
		// For the mentee reading it: why this mentor takes no new request from their startup, null when they do.
		@Nullable MentorRequestBlock requestBlock,
		// For the mentee reading it: the mentor's week or month is full, and when they can meet again; null otherwise.
		@Nullable MeetingsFullResponse meetingsFull,
		// Startups may book the mentor's open times outright (see InstantBookingService).
		boolean instantBooking) {

	/** Without schools, for callers that build a response from parts. */
	public MentorProfileResponse(UUID id, String fullName, String email, String initials, String professionalTitle,
			String company, String availabilityLabel, String responseTimeLabel, String meetingMode,
			String communicationPreference, String mentoringStyle, String fitLabel, String experienceLevel,
			String sectorExperience, String startupStages, List<String> specialties,
			List<String> recommendationReasons, List<MentorEvidenceResponse> recommendationEvidence,
			@Nullable Integer menteeCapacity, String about, int defaultMeetingDurationMinutes, int meetingBufferMinutes,
			@Nullable MeetingFrequency meetingFrequency, @Nullable PrepFileRequirement prepFileRequirement,
			List<MentorLanguage> languages,
			long activeMenteeCount, long completedMentorshipCount, List<String> programNames,
			List<MentorProgramResponse> programs, List<MentorExperienceResponse> experiences, List<String> offerings,
			@Nullable StudentProfileResponse studentProfile) {
		this(id, fullName, email, initials, professionalTitle, company, availabilityLabel, responseTimeLabel,
				meetingMode, communicationPreference, mentoringStyle, fitLabel, experienceLevel, sectorExperience,
				startupStages, specialties, recommendationReasons, recommendationEvidence, menteeCapacity, about,
				defaultMeetingDurationMinutes, meetingBufferMinutes, meetingFrequency, prepFileRequirement, languages,
				activeMenteeCount, completedMentorshipCount, programNames, programs, experiences, offerings,
				studentProfile, List.of(), null, null, false);
	}

	/** Without a student profile, for callers that build a response from parts. */
	public MentorProfileResponse(UUID id, String fullName, String email, String initials, String professionalTitle,
			String company, String availabilityLabel, String responseTimeLabel, String meetingMode,
			String communicationPreference, String mentoringStyle, String fitLabel, String experienceLevel,
			String sectorExperience, String startupStages, List<String> specialties,
			List<String> recommendationReasons, List<MentorEvidenceResponse> recommendationEvidence,
			@Nullable Integer menteeCapacity, String about, int defaultMeetingDurationMinutes, int meetingBufferMinutes,
			@Nullable MeetingFrequency meetingFrequency, @Nullable PrepFileRequirement prepFileRequirement,
			List<MentorLanguage> languages,
			long activeMenteeCount, long completedMentorshipCount, List<String> programNames,
			List<MentorProgramResponse> programs, List<MentorExperienceResponse> experiences, List<String> offerings) {
		this(id, fullName, email, initials, professionalTitle, company, availabilityLabel, responseTimeLabel,
				meetingMode, communicationPreference, mentoringStyle, fitLabel, experienceLevel, sectorExperience,
				startupStages, specialties, recommendationReasons, recommendationEvidence, menteeCapacity, about,
				defaultMeetingDurationMinutes, meetingBufferMinutes, meetingFrequency, prepFileRequirement, languages,
				activeMenteeCount, completedMentorshipCount, programNames, programs, experiences, offerings, null,
				List.of(), null, null, false);
	}

	// Recommendation ranking and its tests build profiles from the matching fields alone.
	public MentorProfileResponse(UUID id, String fullName, String email, String initials, String professionalTitle,
			String company, String availabilityLabel, String responseTimeLabel, String meetingMode,
			String communicationPreference, String mentoringStyle, String fitLabel, String experienceLevel,
			String sectorExperience, String startupStages, List<String> specialties,
			List<String> recommendationReasons, List<MentorEvidenceResponse> recommendationEvidence) {
		this(id, fullName, email, initials, professionalTitle, company, availabilityLabel, responseTimeLabel,
				meetingMode, communicationPreference, mentoringStyle, fitLabel, experienceLevel, sectorExperience,
				startupStages, specialties, recommendationReasons, recommendationEvidence, null, "", 45, 15, null,
				null, List.of(), 0, 0, List.of(), List.of(), List.of(), List.of());
	}

	public static MentorProfileResponse fromEntity(MentorProfile profile) {
		return new MentorProfileResponse(
				profile.getId(), profile.getUser().getFullName(), profile.getUser().getEmail(),
				// From the name as it is now; the stored ones date from the day the profile was made.
				TextUtils.initials(profile.getUser().getFullName()),
				profile.getProfessionalTitle(), profile.getCompany(), profile.getAvailabilityLabel(),
				profile.getResponseTimeLabel(), profile.getMeetingMode(), profile.getCommunicationPreference(),
				profile.getMentoringStyle(), profile.getFitLabel(), profile.getExperienceLevel(),
				profile.getSectorExperience(), profile.getStartupStages(), List.copyOf(profile.getSpecialties()),
				List.copyOf(profile.getRecommendationReasons()),
				profile.getConfirmedEvidence().stream().map(MentorEvidenceResponse::fromEntity).toList(),
				profile.getMenteeCapacity(), profile.getAbout(), profile.getDefaultMeetingDurationMinutes(),
				profile.getMeetingBufferMinutes(), profile.getMeetingFrequency(), profile.getPrepFileRequirement(),
				List.copyOf(profile.getLanguages()), 0, 0, List.of(), List.of(),
				profile.getExperiences().stream().map(MentorExperienceResponse::fromEntity).toList(),
				List.copyOf(profile.getOfferings()), StudentProfileResponse.fromEntity(profile),
				profile.getEducations().stream().map(MentorEducationResponse::fromEntity).toList(), null, null,
				profile.isInstantBooking());
	}

	public MentorProfileResponse withActivity(long activeMentees, long completedMentorships,
			List<MentorProgramResponse> joinedPrograms) {
		return new MentorProfileResponse(id, fullName, email, initials, professionalTitle, company,
				availabilityLabel, responseTimeLabel, meetingMode, communicationPreference, mentoringStyle, fitLabel,
				experienceLevel, sectorExperience, startupStages, specialties, recommendationReasons,
				recommendationEvidence, menteeCapacity, about, defaultMeetingDurationMinutes, meetingBufferMinutes,
				meetingFrequency, prepFileRequirement, languages, activeMentees, completedMentorships,
				joinedPrograms.stream().map(MentorProgramResponse::name).toList(), List.copyOf(joinedPrograms),
				experiences, offerings, studentProfile, educations, requestBlock, meetingsFull,
				instantBooking);
	}

	public MentorProfileResponse withoutEmail() {
		return new MentorProfileResponse(id, fullName, null, initials, professionalTitle, company,
				availabilityLabel, responseTimeLabel, meetingMode, communicationPreference, mentoringStyle, fitLabel,
				experienceLevel, sectorExperience, startupStages, specialties, recommendationReasons,
				recommendationEvidence, menteeCapacity, about, defaultMeetingDurationMinutes, meetingBufferMinutes,
				meetingFrequency, prepFileRequirement, languages, activeMenteeCount, completedMentorshipCount,
				programNames, programs, experiences, offerings, studentProfile, educations, requestBlock, meetingsFull,
				instantBooking);
	}

	public MentorProfileResponse withRecommendation(List<String> reasons, List<MentorEvidenceResponse> evidence) {
		return new MentorProfileResponse(id, fullName, email, initials, professionalTitle, company,
				availabilityLabel, responseTimeLabel, meetingMode, communicationPreference, mentoringStyle, fitLabel,
				experienceLevel, sectorExperience, startupStages, specialties, reasons, evidence, menteeCapacity,
				about, defaultMeetingDurationMinutes, meetingBufferMinutes, meetingFrequency, prepFileRequirement,
				languages, activeMenteeCount, completedMentorshipCount, programNames, programs, experiences,
				offerings, studentProfile, educations, requestBlock, meetingsFull,
				instantBooking);
	}

	public MentorProfileResponse withRequestBlock(@Nullable MentorRequestBlock block) {
		return new MentorProfileResponse(id, fullName, email, initials, professionalTitle, company,
				availabilityLabel, responseTimeLabel, meetingMode, communicationPreference, mentoringStyle, fitLabel,
				experienceLevel, sectorExperience, startupStages, specialties, recommendationReasons,
				recommendationEvidence, menteeCapacity, about, defaultMeetingDurationMinutes, meetingBufferMinutes,
				meetingFrequency, prepFileRequirement, languages, activeMenteeCount, completedMentorshipCount,
				programNames, programs, experiences, offerings, studentProfile, educations, block, meetingsFull,
				instantBooking);
	}

	public MentorProfileResponse withMeetingsFull(@Nullable MeetingsFullResponse full) {
		return new MentorProfileResponse(id, fullName, email, initials, professionalTitle, company,
				availabilityLabel, responseTimeLabel, meetingMode, communicationPreference, mentoringStyle, fitLabel,
				experienceLevel, sectorExperience, startupStages, specialties, recommendationReasons,
				recommendationEvidence, menteeCapacity, about, defaultMeetingDurationMinutes, meetingBufferMinutes,
				meetingFrequency, prepFileRequirement, languages, activeMenteeCount, completedMentorshipCount,
				programNames, programs, experiences, offerings, studentProfile, educations, requestBlock, full,
				instantBooking);
	}
}
