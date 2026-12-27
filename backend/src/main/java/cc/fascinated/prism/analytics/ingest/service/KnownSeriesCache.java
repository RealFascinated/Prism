package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The metric series ClickHouse has been seen to hold, so a batch of series ingest already knows needs no lookup. It is
 * a bounded least-recently-used map from project and fingerprint to the metric and kind of the series; the least
 * recently used entry is dropped at {@value #MAXIMUM_SIZE} entries, and a dropped series costs one lookup the next time
 * it is reported.
 * <p>
 * Entries come only from lookup results, never from a series a batch is about to write, because those rows are not
 * visible to a lookup until ClickHouse has flushed its insert buffer. Every forget bumps a generation, and a lookup
 * remembers its results only when no forget happened since it read the generation, so a lookup that raced a deletion
 * cannot put the deleted series back.
 */
@Component
public class KnownSeriesCache {

	static final int MAXIMUM_SIZE = 100_000;

	private final Map<SeriesKey, KnownSeries> series = new LinkedHashMap<>(16, 0.75f, true) {

		@Override
		protected boolean removeEldestEntry(Map.Entry<SeriesKey, KnownSeries> eldest) {
			return size() > MAXIMUM_SIZE;
		}
	};
	private long generation;

	/**
	 * Reads the generation a lookup holds while it queries ClickHouse, to pass to {@link #remember} afterwards.
	 *
	 * @return the current generation
	 */
	public synchronized long generation() {
		return generation;
	}

	/**
	 * Looks a series up and marks it as recently used.
	 *
	 * @param projectId   the project
	 * @param metric      the metric name the point carries
	 * @param fingerprint the fingerprint of the point's metric and labels
	 * @return the kind the series was stored with, or {@code null} when it is not remembered, or when the remembered
	 *         series has another metric name because two series share a fingerprint
	 */
	public synchronized MetricKind kindOf(UUID projectId, String metric, long fingerprint) {
		KnownSeries known = series.get(new SeriesKey(projectId, fingerprint));
		return known != null && known.metric().equals(metric) ? known.kind() : null;
	}

	/**
	 * Remembers a series that a lookup found in ClickHouse, unless a forget happened since the lookup read its
	 * generation: the series may have been deleted meanwhile, and remembering it would make ingest reject a later
	 * point of that metric under another kind.
	 *
	 * @param lookupGeneration the generation read before the lookup started
	 * @param projectId        the project
	 * @param metric           the metric name of the series
	 * @param fingerprint      the fingerprint of the series
	 * @param kind             the kind the series is stored with
	 */
	public synchronized void remember(long lookupGeneration, UUID projectId, String metric, long fingerprint,
		MetricKind kind) {
		if (lookupGeneration != generation) {
			return;
		}
		series.put(new SeriesKey(projectId, fingerprint), new KnownSeries(metric, kind));
	}

	/**
	 * Forgets every remembered series of the metrics, after their series rows were deleted.
	 *
	 * @param projectId the project
	 * @param metrics   the deleted metric names
	 */
	public synchronized void forgetMetrics(UUID projectId, Collection<String> metrics) {
		generation++;
		Set<String> names = Set.copyOf(metrics);
		series.entrySet().removeIf((entry) -> entry.getKey().projectId().equals(projectId)
			&& names.contains(entry.getValue().metric()));
	}

	/**
	 * Forgets every remembered series of a project, after series were deleted by label or the project was deleted.
	 *
	 * @param projectId the project
	 */
	public synchronized void forgetProject(UUID projectId) {
		generation++;
		series.keySet().removeIf((key) -> key.projectId().equals(projectId));
	}

	private record SeriesKey(UUID projectId, long fingerprint) {
	}

	private record KnownSeries(String metric, MetricKind kind) {
	}
}
