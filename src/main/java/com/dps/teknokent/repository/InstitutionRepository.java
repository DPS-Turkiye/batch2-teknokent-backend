package com.dps.teknokent.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.Institution;

import jakarta.persistence.LockModeType;

public interface InstitutionRepository extends JpaRepository<Institution, UUID> {

	List<Institution> findAllByOrderByNameAsc();

	/** Locked until the transaction ends: an edit, a logo change or a deletion of the institution. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from Institution i where i.id = :id")
	Optional<Institution> findByIdForUpdate(@Param("id") UUID id);

	/**
	 * Shared lock until the transaction ends: a program is being put under the institution, so a deletion waits and
	 * then sees the program, or goes first and the program is refused.
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select i from Institution i where i.id = :id")
	Optional<Institution> findByIdForShare(@Param("id") UUID id);
}
