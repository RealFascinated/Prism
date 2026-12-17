package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Publishes {@code minecraft.mobs} by type. The types that get their own series are chosen in a fixed order, so the
 * same server always shows the same types: the common hostile and passive mobs first, then the rest by name. Everything
 * beyond the limit is summed as {@code other}. A type that disappears gets one zero and is not repeated afterwards.
 */
final class MobCollector implements Collector<Map<String, Long>> {

	/** The mob types that always get their own series when present. */
	static final List<String> PRIORITY_TYPES = List.of("zombie", "skeleton", "creeper", "turtle");

	private static final String MOBS = "minecraft.mobs";
	private static final String TYPE_LABEL = "type";
	private static final String OTHER = "other";

	private final WorldTally tally;
	private final int maxTypes;
	private Set<String> publishedTypes = new HashSet<>();

	/**
	 * Creates the collector.
	 *
	 * @param tally the counts the world listener keeps
	 * @param maxTypes how many mob types get their own series, 1 to 256
	 */
	MobCollector(WorldTally tally, int maxTypes) {
		this.tally = tally;
		this.maxTypes = maxTypes;
	}

	@Override
	public CompletionStage<Map<String, Long>> collect() {
		return CompletableFuture.completedFuture(tally.snapshot().mobsByType());
	}

	@Override
	public void publish(Map<String, Long> mobsByType, MetricSink sink) {
		Map<String, Long> desired = summarize(mobsByType, maxTypes);
		for (Map.Entry<String, Long> entry : desired.entrySet()) {
			sink.gauge(MOBS, Map.of(TYPE_LABEL, entry.getKey()), entry.getValue());
		}
		for (String goneType : publishedTypes) {
			if (!desired.containsKey(goneType)) {
				sink.gauge(MOBS, Map.of(TYPE_LABEL, goneType), 0);
			}
		}
		publishedTypes = new HashSet<>(desired.keySet());
	}

	/**
	 * Picks the types that get their own series and sums the rest as {@code other}. Types with no mobs are left out.
	 *
	 * @param mobsByType the count of each mob type that is present
	 * @param maxTypes how many types get their own series
	 * @return the series values by type, with {@code other} only when some types were summed
	 */
	static Map<String, Long> summarize(Map<String, Long> mobsByType, int maxTypes) {
		Map<String, Long> present = new TreeMap<>(mobsByType);
		present.values().removeIf((count) -> count <= 0);
		List<String> order = new ArrayList<>();
		for (String priority : PRIORITY_TYPES) {
			if (present.containsKey(priority)) {
				order.add(priority);
			}
		}
		for (String type : present.keySet()) {
			if (!PRIORITY_TYPES.contains(type)) {
				order.add(type);
			}
		}
		Map<String, Long> summary = new LinkedHashMap<>();
		long residual = 0;
		for (String type : order) {
			if (summary.size() < maxTypes) {
				summary.put(type, present.get(type));
			} else {
				residual += present.get(type);
			}
		}
		if (residual > 0) {
			summary.put(OTHER, residual);
		}
		return summary;
	}
}
