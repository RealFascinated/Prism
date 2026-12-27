package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import java.util.List;
import java.util.UUID;

/**
 * Everything one collection produced, frozen. A failed write is retried with the same batch and the same token, so
 * ClickHouse drops the parts of it that did land the first time.
 *
 * @param token identifies the batch for deduplication; stays the same across retries
 * @param metrics the points, all of one window
 * @param events the slow query events taken in the window
 * @param commits the actions that make the state this batch advanced final, run once it is stored
 */
record StagedBatch(UUID token, List<ValidatedMetric> metrics, List<ValidatedEvent> events, List<Runnable> commits) {

	StagedBatch {
		metrics = List.copyOf(metrics);
		events = List.copyOf(events);
		commits = List.copyOf(commits);
	}

	boolean isEmpty() {
		return metrics.isEmpty() && events.isEmpty();
	}

	void commit() {
		commits.forEach(Runnable::run);
	}
}
