package com.dps.teknokent.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.ProgramClashNotice;

public interface ProgramClashNoticeRepository extends JpaRepository<ProgramClashNotice, UUID> {

	List<ProgramClashNotice> findByOrganizationIdAndFirstProgramIdAndSecondProgramId(UUID organizationId,
			UUID firstProgramId, UUID secondProgramId);
}
