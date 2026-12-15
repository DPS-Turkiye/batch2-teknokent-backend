package com.dps.teknokent.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.Institution;

public interface InstitutionRepository extends JpaRepository<Institution, UUID> {

	List<Institution> findAllByOrderByNameAsc();
}
