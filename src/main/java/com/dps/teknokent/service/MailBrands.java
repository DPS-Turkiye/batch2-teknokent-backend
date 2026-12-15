package com.dps.teknokent.service;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.DefaultInstitution;
import com.dps.teknokent.entity.Institution;
import com.dps.teknokent.repository.InstitutionRepository;

/** The {@link MailBrand} of a program's institution, its logo linked on the API's own public address. */
@Component
public class MailBrands {

	private final InstitutionRepository institutionRepository;
	private final String apiPublicUrl;

	MailBrands(InstitutionRepository institutionRepository,
			@Value("${app.mail.api-public-url:https://api.menton.com.tr}") String apiPublicUrl) {
		this.institutionRepository = institutionRepository;
		this.apiPublicUrl = apiPublicUrl.trim().replaceAll("/+$", "");
	}

	/** ODTÜ Teknokent, or an institution that cannot be read, keeps the original wording. */
	@Transactional(readOnly = true)
	public MailBrand of(UUID institutionId) {
		if (DefaultInstitution.is(institutionId)) {
			return MailBrand.ODTU_TEKNOKENT;
		}
		return institutionRepository.findById(institutionId).map(this::brandOf).orElse(MailBrand.ODTU_TEKNOKENT);
	}

	private MailBrand brandOf(Institution institution) {
		String path = InstitutionService.logoPath(institution);
		return new MailBrand(institution.getName(), path == null ? null : apiPublicUrl + path);
	}
}
