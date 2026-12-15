package com.dps.teknokent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.dps.teknokent.domain.DefaultInstitution;
import com.dps.teknokent.domain.InstitutionKind;
import com.dps.teknokent.entity.Institution;
import com.dps.teknokent.repository.InstitutionRepository;

class MailBrandsTest {

	private static final UUID BILKENT = UUID.fromString("00000000-0000-0000-0000-000000000b11");
	private static final UUID LOGO = UUID.fromString("00000000-0000-0000-0000-0000000001a1");

	private final InstitutionRepository institutionRepository = mock(InstitutionRepository.class);
	private final MailBrands brands = new MailBrands(institutionRepository, " https://api.example.test/ ");

	@Test
	void odtuTeknokentKeepsItsOriginalWordingWithoutALookup() {
		assertThat(brands.of(DefaultInstitution.ID)).isEqualTo(MailBrand.ODTU_TEKNOKENT);
		assertThat(MailBrand.ODTU_TEKNOKENT.isOdtuTeknokent()).isTrue();
		verifyNoInteractions(institutionRepository);
	}

	@Test
	void anotherInstitutionSignsWithItsNameAndItsLogoOnTheApisAddress() {
		Institution bilkent = institution();
		bilkent.setLogoDocumentId(LOGO);
		when(institutionRepository.findById(BILKENT)).thenReturn(Optional.of(bilkent));

		MailBrand brand = brands.of(BILKENT);

		assertThat(brand.isOdtuTeknokent()).isFalse();
		assertThat(brand).isEqualTo(new MailBrand("Bilkent Cyberpark",
				"https://api.example.test/api/public/institutions/" + BILKENT + "/logo?v=" + LOGO));
	}

	@Test
	void anInstitutionWithoutALogoSignsWithItsNameOnly() {
		when(institutionRepository.findById(BILKENT)).thenReturn(Optional.of(institution()));

		assertThat(brands.of(BILKENT)).isEqualTo(new MailBrand("Bilkent Cyberpark", null));
	}

	@Test
	void anInstitutionThatCannotBeReadFallsBackToTheOriginalWording() {
		when(institutionRepository.findById(BILKENT)).thenReturn(Optional.empty());

		assertThat(brands.of(BILKENT)).isEqualTo(MailBrand.ODTU_TEKNOKENT);
	}

	@Test
	void anEmptyAddressSettingFallsBackToTheLiveApi() {
		Institution bilkent = institution();
		bilkent.setLogoDocumentId(LOGO);
		when(institutionRepository.findById(BILKENT)).thenReturn(Optional.of(bilkent));

		assertThat(new MailBrands(institutionRepository, " ").of(BILKENT).logoUrl())
				.startsWith("https://api.menton.com.tr/api/public/institutions/");
	}

	private static Institution institution() {
		Institution institution = new Institution();
		institution.setId(BILKENT);
		institution.setName("Bilkent Cyberpark");
		institution.setKind(InstitutionKind.TECHNOPARK);
		return institution;
	}
}
