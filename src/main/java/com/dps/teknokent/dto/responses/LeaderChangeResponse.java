package com.dps.teknokent.dto.responses;

/** Whether the coordinator still has to approve; false when the startup is in no program and already has its leader. */
public record LeaderChangeResponse(boolean waitingForApproval) {
}
