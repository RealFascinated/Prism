package cc.fascinated.prism.analytics.clickhouse.rebuild;

import cc.fascinated.prism.common.exception.ApiException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;

/**
 * What the rest of the application must honour while the {@code events} table is rebuilt: ingest stops while the new
 * table is swapped in, and a mutation of {@code events} must not run while history is being copied, because a row it
 * changed or deleted after the copy passed it would come back.
 */
public class EventsRebuildGate {

	private final Supplier<EventsRebuildPhase> phase;
	private final BooleanSupplier ingestPaused;

	/**
	 * Creates the gate over the rebuild state.
	 *
	 * @param phase reads the current phase
	 * @param ingestPaused reads whether ingest is paused
	 */
	public EventsRebuildGate(Supplier<EventsRebuildPhase> phase, BooleanSupplier ingestPaused) {
		this.phase = phase;
		this.ingestPaused = ingestPaused;
	}

	/**
	 * The error ingest is refused with while the table swap holds writes still.
	 *
	 * @return 503 {@code ingest_paused}
	 */
	public static ApiException ingestPaused() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ingest_paused",
			"Events are paused for a moment while storage is upgraded. Retry shortly.");
	}

	/**
	 * Rejects ingest that does not come through an API key, while the swap holds writes still.
	 *
	 * @throws ApiException 503 {@code ingest_paused} during the swap
	 */
	public void requireIngestOpen() {
		if (ingestPaused.getAsBoolean()) {
			throw ingestPaused();
		}
	}

	/**
	 * Runs a mutation of {@code events} only when no copy is under way, before and after it. A mutation that started just
	 * as the copy began is reported as failed, so its caller repeats it once the rebuild is over and the repeat reaches
	 * the new table; the rows the first run already changed stay changed.
	 *
	 * @param mutation the statements that change {@code events}
	 * @throws IllegalStateException while the table is being rebuilt
	 */
	public void runMutation(Runnable mutation) {
		requireMutable(phase.get());
		mutation.run();
		requireMutable(phase.get());
	}

	private static void requireMutable(EventsRebuildPhase phase) {
		if (!phase.allowsMutations()) {
			throw new IllegalStateException("The events table is being rebuilt (" + phase
				+ "); the change is repeated when the rebuild is over");
		}
	}
}
