package cc.fascinated.prism.analytics.clickhouse.rebuild;

/**
 * Where the one-time rebuild of the {@code events} table is. Each phase ends by moving to the next; {@link #DONE} and
 * {@link #VERIFY_FAILED} are final.
 */
public enum EventsRebuildPhase {

	/** Nothing has been copied yet. */
	PENDING,

	/** History is copied into the new table in slices while ingest keeps writing to the old one. */
	COPYING,

	/** Ingest is paused so writes that were already accepted reach the old table. */
	PAUSING,

	/** The last rows are copied and the tables and views are swapped. */
	SWITCHING,

	/** The swapped-in table is compared with the old one before the old one is dropped. */
	VERIFYING,

	/** The comparison found a difference; the old table is kept for inspection. */
	VERIFY_FAILED,

	/** The new table serves every query and the old one is gone. */
	DONE;

	/**
	 * Tells whether a mutation of {@code events} may start in this phase: before the copy has begun or after it is
	 * over, so no copied row can be changed behind the copy's back.
	 *
	 * @return {@code true} in {@link #PENDING}, {@link #DONE} and {@link #VERIFY_FAILED}
	 */
	public boolean allowsMutations() {
		return this == PENDING || this == DONE || this == VERIFY_FAILED;
	}
}
