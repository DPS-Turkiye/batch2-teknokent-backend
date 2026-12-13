package com.dps.teknokent.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.entity.MentorHoursAnnouncement;

import jakarta.persistence.LockModeType;

public interface MentorHoursAnnouncementRepository extends JpaRepository<MentorHoursAnnouncement, UUID> {

	/** The mentor's row locked until the transaction ends, so a change and two sending instances take turns. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from MentorHoursAnnouncement a where a.mentorId = :mentorId")
	Optional<MentorHoursAnnouncement> findLockedByMentorId(@Param("mentorId") UUID mentorId);

	/** Mentors whose last change is from {@code changedBy} or before, and whose last mail is too. */
	@Query("""
			select a.mentorId from MentorHoursAnnouncement a
			where a.changedAt <= :changedBy and (a.mailedAt is null or a.mailedAt <= :mailedBy)
			order by a.changedAt
			""")
	List<UUID> findDueMentorIds(@Param("changedBy") Instant changedBy, @Param("mailedBy") Instant mailedBy);
}
