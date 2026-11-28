package com.dps.teknokent.dto.requests;

import java.util.UUID;

/** The requester is the caller; {@code requesterId} names them only on the proxy's service credentials. */
public record WithdrawMentorshipRequest(UUID requesterId) {
}
