package com.dps.teknokent.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.dps.teknokent.entity.MentorshipRequestMessage;

public interface MentorshipRequestMessageRepository extends JpaRepository<MentorshipRequestMessage, UUID> {

	@EntityGraph(attributePaths = "document")
	List<MentorshipRequestMessage> findByRequestIdOrderByCreatedAtAsc(UUID requestId);

	@EntityGraph(attributePaths = "document")
	List<MentorshipRequestMessage> findByRequestIdInOrderByCreatedAtAsc(Collection<UUID> requestIds);

	List<MentorshipRequestMessage> findByDocumentId(UUID documentId);
}
