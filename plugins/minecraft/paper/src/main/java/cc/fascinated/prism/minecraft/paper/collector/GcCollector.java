package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.lang.management.ManagementFactory;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * Publishes {@code minecraft.gc_collections} and {@code minecraft.gc_time_ms} for each JVM garbage collector, as the
 * increase since the previous published round. The baseline is taken when the collector is created, so the first round
 * does not count collections from before the server connected. A round with no increase publishes nothing.
 */
final class GcCollector implements Collector<List<GcCollector.Reading>> {

	private static final String COLLECTIONS = "minecraft.gc_collections";
	private static final String TIME = "minecraft.gc_time_ms";
	private static final String GC_LABEL = "gc";

	private final Supplier<List<Reading>> source;
	private final Map<String, Reading> previous = new HashMap<>();

	/**
	 * Creates the collector and takes the baseline the first round counts from.
	 *
	 * @param source reads the cumulative counts of every collector
	 */
	GcCollector(Supplier<List<Reading>> source) {
		this.source = source;
		for (Reading reading : source.get()) {
			previous.put(reading.collector(), reading);
		}
	}

	/**
	 * Reads the JVM's garbage collectors, the way the beans report them.
	 *
	 * @return one reading per garbage collector
	 */
	static List<Reading> readJvmCollectors() {
		return ManagementFactory.getGarbageCollectorMXBeans().stream()
			.map((bean) -> new Reading(bean.getName(), bean.getCollectionCount(), bean.getCollectionTime()))
			.toList();
	}

	@Override
	public CompletionStage<List<Reading>> collect() {
		return CompletableFuture.completedFuture(source.get());
	}

	@Override
	public void publish(List<Reading> readings, MetricSink sink) {
		for (Reading reading : readings) {
			Reading earlier = previous.get(reading.collector());
			long collections = reading.collections() - (earlier == null ? 0 : earlier.collections());
			long timeMillis = reading.timeMillis() - (earlier == null ? 0 : earlier.timeMillis());
			Map<String, String> labels = Map.of(GC_LABEL, reading.collector());
			if (collections > 0) {
				sink.counter(COLLECTIONS, labels, collections);
			}
			if (timeMillis > 0) {
				sink.counter(TIME, labels, timeMillis);
			}
		}
		previous.clear();
		for (Reading reading : readings) {
			previous.put(reading.collector(), reading);
		}
	}

	/**
	 * The cumulative counts of one garbage collector since the JVM started.
	 *
	 * @param collector the collector's name, for example {@code G1 Young Generation}
	 * @param collections the collections so far; a negative count means the JVM does not report one and is read as 0
	 * @param timeMillis the time spent collecting so far in milliseconds; a negative value is read as 0
	 */
	record Reading(String collector, long collections, long timeMillis) {

		/**
		 * Clamps the counts the JVM reports as undefined to 0, so an undefined count never reads as a decrease.
		 */
		Reading {
			collections = Math.max(0, collections);
			timeMillis = Math.max(0, timeMillis);
		}
	}
}
