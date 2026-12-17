package cc.fascinated.prism.analytics.game.minecraft.server.model;

/**
 * The stages of a server deletion, in the order the job runs them. A stage starts only after the previous one finished
 * every unit, and the stored stage and unit count let a restarted job continue where it stopped.
 */
public enum MinecraftServerDeletionStage {

	/** Waits until the ingest requests that passed the check before the tombstone have written and flushed their rows. */
	DRAINING_INGEST,
	/** Removes the server's events, traits and votes. */
	DELETING_EVENTS,
	/** Removes the server's metric points, then verifies none are left. */
	DELETING_METRICS,
	/** Removes the server's metric series last and verifies the events and series are gone. */
	DELETING_SERIES;

	/**
	 * Returns the stage that follows this one.
	 *
	 * @return the next stage, or {@code null} after the last one
	 */
	public MinecraftServerDeletionStage next() {
		return this == DELETING_SERIES ? null : values()[ordinal() + 1];
	}
}
