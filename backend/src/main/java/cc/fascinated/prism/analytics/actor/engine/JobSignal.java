package cc.fascinated.prism.analytics.actor.engine;

import java.util.concurrent.CancellationException;

/**
 * Tells a long job that its result is no longer wanted. A job asks between its statements, so a cancelled one stops
 * writing soon and never in the middle of a statement.
 */
final class JobSignal {

	private volatile boolean cancelled;

	void cancel() {
		cancelled = true;
	}

	boolean isCancelled() {
		return cancelled;
	}

	/**
	 * Ends a cancelled job.
	 *
	 * @throws CancellationException when the job was cancelled
	 */
	void requireWanted() {
		if (cancelled) {
			throw new CancellationException("The job is no longer wanted");
		}
	}
}
