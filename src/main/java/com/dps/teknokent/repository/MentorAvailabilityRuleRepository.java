package com.dps.teknokent.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.MentorAvailabilityRule;

import jakarta.persistence.LockModeType;

public interface MentorAvailabilityRuleRepository extends JpaRepository<MentorAvailabilityRule, UUID> {

	List<MentorAvailabilityRule> findByMentorIdOrderByDayOfWeekAscStartTimeAsc(UUID mentorId);

	/** The mentor's rule, locked until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from MentorAvailabilityRule r where r.id = :id and r.mentor.id = :mentorId")
	Optional<MentorAvailabilityRule> findLockedByIdAndMentorId(@Param("id") UUID id, @Param("mentorId") UUID mentorId);

	/** The rule locked until the transaction ends; empty once it has been deleted. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from MentorAvailabilityRule r where r.id = :id")
	Optional<MentorAvailabilityRule> findLockedById(@Param("id") UUID id);

	@Query("select r.id from MentorAvailabilityRule r order by r.id")
	List<UUID> findAllIds();

	boolean existsByMentorIdAndDayOfWeekAndStartTime(UUID mentorId, short dayOfWeek, java.time.LocalTime startTime);
}
