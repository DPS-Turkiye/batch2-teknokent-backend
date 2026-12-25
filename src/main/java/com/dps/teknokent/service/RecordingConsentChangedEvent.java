package com.dps.teknokent.service;

/** Someone in the room no longer agrees to the recording, so its bot may have to leave now. */
public record RecordingConsentChangedEvent(String platform, String nativeMeetingId) {
}
