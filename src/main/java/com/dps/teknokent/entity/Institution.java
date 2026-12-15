package com.dps.teknokent.entity;

import java.time.Instant;
import java.util.UUID;

import com.dps.teknokent.domain.InstitutionKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The body a program runs for (a university, a technopark, a company...). Not a startup team: that is
 * {@link Organization}. The logo is a stored file of kind {@code institution-logo}, served without sign-in.
 */
@Entity
@Table(name = "institution")
@Getter
@Setter
@NoArgsConstructor
public class Institution {

	@Id
	private UUID id;

	@Column(nullable = false, length = 120)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 32)
	private InstitutionKind kind;

	@Column(name = "logo_document_id")
	private UUID logoDocumentId;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
