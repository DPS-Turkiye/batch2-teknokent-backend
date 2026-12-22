package com.dps.teknokent.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.AdminReport;

public interface AdminReportRepository extends JpaRepository<AdminReport, UUID> {

	@EntityGraph(attributePaths = "createdBy")
	List<AdminReport> findAllByOrderByCreatedAtDesc();
}
