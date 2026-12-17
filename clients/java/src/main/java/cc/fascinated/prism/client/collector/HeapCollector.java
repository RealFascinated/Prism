package cc.fascinated.prism.client.collector;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Publishes the JVM's used heap. The heap is read on the collector worker, not on the round's timer thread.
 */
public final class HeapCollector implements Collector<HeapCollector.Snapshot> {

	private final String metricName;

	/**
	 * Publishes the used heap to the given gauge, with the default labels of the client.
	 *
	 * @param metricName the gauge the used heap in bytes is published to, for example {@code minecraft.heap_used_bytes}
	 */
	public HeapCollector(String metricName) {
		this.metricName = Objects.requireNonNull(metricName, "metricName");
	}

	@Override
	public CompletionStage<Snapshot> collect() {
		Runtime runtime = Runtime.getRuntime();
		return CompletableFuture.completedFuture(new Snapshot(runtime.totalMemory() - runtime.freeMemory()));
	}

	@Override
	public void publish(Snapshot snapshot, MetricSink sink) {
		sink.gauge(metricName, Map.of(), snapshot.usedBytes());
	}

	/**
	 * A reading of the heap taken on the collector worker.
	 *
	 * @param usedBytes the heap in use, in bytes
	 */
	public record Snapshot(long usedBytes) {
	}
}
