package com.dps.teknokent;

/**
 * PostgreSQL functions the application calls that the H2 test database lacks, registered on each connection by the
 * test datasource URL ({@code INIT=CREATE ALIAS ...} in {@code src/test/resources/application.yml}).
 */
public final class H2PostgresFunctions {

	private H2PostgresFunctions() {
	}

	/**
	 * Stands in for {@code pg_advisory_xact_lock}: H2 has no advisory locks, so it takes none. What a lock keeps apart
	 * is tested with row locks, which H2 has.
	 */
	public static void advisoryXactLock(long key) {
		// Nothing to take on H2.
	}
}
