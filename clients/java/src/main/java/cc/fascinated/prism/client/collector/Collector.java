package cc.fascinated.prism.client.collector;

import java.util.concurrent.CompletionStage;

/**
 * Reads a snapshot of something that is not cheap or safe to read on the caller's thread, then turns it into gauges.
 *
 * <p>{@link #collect()} runs on a collector worker, never on the thread that schedules the round, and may complete
 * later than the round's timeout; the result of a late round is discarded. {@link #publish} runs only after a
 * successful collection and writes the snapshot's gauges to the sink.
 *
 * @param <T> the snapshot type
 */
public interface Collector<T> {

	/**
	 * Reads the snapshot. Return a stage that completes when the snapshot is ready; a failed stage or an exception
	 * counts as a failed round.
	 *
	 * @return the stage with the snapshot
	 */
	CompletionStage<T> collect();

	/**
	 * Writes the gauges of a snapshot. Runs on a collector worker after a successful collection.
	 *
	 * @param snapshot the snapshot returned by {@link #collect()}
	 * @param sink receives the gauges
	 */
	void publish(T snapshot, MetricSink sink);
}
