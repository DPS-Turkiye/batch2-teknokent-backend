package com.dps.teknokent.dto.responses;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MentorshipRequestMessageType;
import com.dps.teknokent.entity.MentorshipRequestMessage;
import com.dps.teknokent.entity.StoredDocument;

public record MentorshipRequestMessageResponse(
		UUID id,
		UUID authorId,
		String authorName,
		MentorshipRequestMessageType messageType,
		String body,
		Instant createdAt,
		/* The file sent with the message; both null when there is none or it was deleted. */
		@Nullable UUID documentId,
		@Nullable String fileName) {

	public static MentorshipRequestMessageResponse fromEntity(MentorshipRequestMessage message) {
		StoredDocument document = message.getDocument();
		return new MentorshipRequestMessageResponse(
				message.getId(),
				message.getAuthor().getId(),
				message.getAuthor().getFullName(),
				message.getMessageType(),
				message.getBody(),
				message.getCreatedAt(),
				document == null ? null : document.getId(),
				document == null ? null : document.getOriginalFilename());
	}
}
