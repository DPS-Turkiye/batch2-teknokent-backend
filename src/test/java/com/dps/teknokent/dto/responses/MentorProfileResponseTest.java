package com.dps.teknokent.dto.responses;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorProfile;

class MentorProfileResponseTest {

	@Test
	void theInitialsFollowARename() {
		AppUser mentor = new AppUser();
		mentor.setFullName("Nihan Öztürk");
		MentorProfile profile = MentorProfile.blankFor(mentor, 1);

		mentor.setFullName("Nihan Ak");

		assertThat(MentorProfileResponse.fromEntity(profile).initials()).isEqualTo("NA");
	}
}
