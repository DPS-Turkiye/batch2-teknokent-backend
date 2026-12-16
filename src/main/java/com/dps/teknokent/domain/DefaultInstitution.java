package com.dps.teknokent.domain;

import java.util.UUID;

/**
 * ODTÜ Teknokent, the institution every program belonged to before there were others (V139 creates it with this id).
 * Its programs keep the original wording and mail logo, and it cannot be deleted.
 */
public final class DefaultInstitution {

	public static final UUID ID = UUID.fromString("a1650000-0000-4000-8000-000000000001");

	private DefaultInstitution() {
	}

	public static boolean is(UUID institutionId) {
		return ID.equals(institutionId);
	}
}
