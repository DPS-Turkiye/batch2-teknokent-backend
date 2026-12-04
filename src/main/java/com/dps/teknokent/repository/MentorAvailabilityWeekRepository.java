package com.dps.teknokent.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.MentorAvailabilityWeek;

/**
 * Each mark is one conditional update that returns whether it took, so the Monday job and the mentor's own changes
 * can write the same row at once without one undoing the other, and a mail goes out only for the mark that took.
 */
public interface MentorAvailabilityWeekRepository extends JpaRepository<MentorAvailabilityWeek, UUID> {

	Optional<MentorAvailabilityWeek> findByMentorIdAndWeekStart(UUID mentorId, LocalDate weekStart);

	boolean existsByMentorIdAndWeekStart(UUID mentorId, LocalDate weekStart);

	@Modifying(flushAutomatically = true)
	@Query("""
			update MentorAvailabilityWeek w set w.firstMailedAt = :now
			where w.mentorId = :mentorId and w.weekStart = :weekStart
			and w.firstMailedAt is null and w.confirmedAt is null
			""")
	int markFirstMailed(@Param("mentorId") UUID mentorId, @Param("weekStart") LocalDate weekStart,
			@Param("now") Instant now);

	/** Only once the first mail went out at or before {@code firstMailedBy}. */
	@Modifying(flushAutomatically = true)
	@Query("""
			update MentorAvailabilityWeek w set w.secondMailedAt = :now
			where w.mentorId = :mentorId and w.weekStart = :weekStart
			and w.firstMailedAt <= :firstMailedBy and w.secondMailedAt is null and w.confirmedAt is null
			""")
	int markSecondMailed(@Param("mentorId") UUID mentorId, @Param("weekStart") LocalDate weekStart,
			@Param("now") Instant now, @Param("firstMailedBy") Instant firstMailedBy);

	@Modifying(flushAutomatically = true)
	@Query("""
			update MentorAvailabilityWeek w set w.confirmedAt = :now
			where w.mentorId = :mentorId and w.weekStart = :weekStart and w.confirmedAt is null
			""")
	int markConfirmed(@Param("mentorId") UUID mentorId, @Param("weekStart") LocalDate weekStart,
			@Param("now") Instant now);

	@Modifying(flushAutomatically = true)
	@Query("""
			update MentorAvailabilityWeek w set w.dismissedAt = :now
			where w.mentorId = :mentorId and w.weekStart = :weekStart and w.dismissedAt is null
			""")
	int markDismissed(@Param("mentorId") UUID mentorId, @Param("weekStart") LocalDate weekStart,
			@Param("now") Instant now);
}
