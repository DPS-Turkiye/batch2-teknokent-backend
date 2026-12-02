package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.ProgramWeekMaterial;

public interface ProgramWeekMaterialRepository extends JpaRepository<ProgramWeekMaterial, UUID> {

	List<ProgramWeekMaterial> findByProgramIdOrderByWeekNumberAscCreatedAtAsc(UUID programId);

	List<ProgramWeekMaterial> findByProgramIdAndWeekNumberInOrderByWeekNumberAscCreatedAtAsc(UUID programId,
			Collection<Integer> weekNumbers);

	Optional<ProgramWeekMaterial> findByIdAndProgramId(UUID id, UUID programId);

	long countByProgramIdAndWeekNumber(UUID programId, int weekNumber);

	@Query("select distinct m.weekNumber from ProgramWeekMaterial m where m.programId = :programId")
	List<Integer> findWeekNumbersByProgramId(@Param("programId") UUID programId);
}
