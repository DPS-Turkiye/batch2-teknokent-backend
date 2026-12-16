package com.dps.teknokent.service;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.DefaultInstitution;
import com.dps.teknokent.entity.Institution;
import com.dps.teknokent.repository.InstitutionRepository;

import lombok.extern.slf4j.Slf4j;

/** The {@link MailBrand} of a program's institution, its logo linked on the API's own public address. */
@Slf4j
@Component
public class MailBrands {

	private static final String DEFAULT_API_PUBLIC_URL = "https://api.menton.com.tr";

	private final InstitutionRepository institutionRepository;
	private final String apiPublicUrl;

	MailBrands(InstitutionRepository institutionRepository,
			@Value("${app.mail.api-public-url:https://api.menton.com.tr}") String apiPublicUrl) {
		this.institutionRepository = institutionRepository;
		// A declared but empty APP_API_PUBLIC_URL binds "", which would leave mail clients a relative, broken logo
		// link.
		String url = apiPublicUrl.isBlank() ? DEFAULT_API_PUBLIC_URL : apiPublicUrl.trim();
		this.apiPublicUrl = url.replaceAll("/+$", "");
	}

	/** ODTÜ Teknokent, or an institution that cannot be read, keeps the original wording. */
	@Transactional(readOnly = true)
	public MailBrand of(UUID institutionId) {
		if (DefaultInstitution.is(institutionId)) {
			return MailBrand.ODTU_TEKNOKENT;
		}
		return institutionRepository.findById(institutionId).map(this::brandOf).orElseGet(() -> {
			log.warn("Institution {} of a program could not be read; its mail keeps the ODTÜ Teknokent wording",
					institutionId);
			return MailBrand.ODTU_TEKNOKENT;
		});
	}

	private MailBrand brandOf(Institution institution) {
		String path = InstitutionService.logoPath(institution);
		return new MailBrand(institution.getName(), path == null ? null : apiPublicUrl + path);
	}
}
