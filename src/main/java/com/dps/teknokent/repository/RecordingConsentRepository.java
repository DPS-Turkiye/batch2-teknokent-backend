package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.RecordingConsent;

public interface RecordingConsentRepository extends JpaRepository<RecordingConsent, UUID> {

	List<RecordingConsent> findByMeetingIdInOrderByRecordedAtAsc(Collection<UUID> meetingIds);

	List<RecordingConsent> findByUserIdOrderByRecordedAtAsc(UUID userId);
}
