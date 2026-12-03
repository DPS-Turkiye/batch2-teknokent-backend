package com.dps.teknokent.dto.responses;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.Organization;

/**
 * A person as the people related to them see them from a profile picture: no e-mail, phone, contact preferences
 * or documents, so a mentor can open a mentee without reading how to reach them.
 */
public record PersonPublicProfileResponse(
		UUID id,
		String fullName,
		UserRole role,
		@Nullable String jobTitle,
		@Nullable UUID organizationId,
		@Nullable String organizationName,
		boolean personalOrganization,
		@Nullable String bio,
		@Nullable String linkedinUrl,
		List<String> expertise) {

	public static PersonPublicProfileResponse fromEntity(AppUser user) {
		Organization organization = user.getOrganization();
		return new PersonPublicProfileResponse(
				user.getId(), user.getFullName(), user.getRole(), user.getJobTitle(),
				organization == null ? null : organization.getId(), Organization.visibleName(organization),
				organization != null && organization.isPersonal(), user.getBio(), user.getLinkedinUrl(),
				List.copyOf(user.getExpertise()));
	}
}
