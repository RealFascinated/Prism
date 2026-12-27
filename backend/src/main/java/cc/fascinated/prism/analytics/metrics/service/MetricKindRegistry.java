package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.metrics.model.MetricKindRow;
import cc.fascinated.prism.analytics.metrics.repository.MetricKindRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The one kind of every metric of a project. A metric's kind is fixed by the first series reported under its name, so
 * ingest checks later series against it and a query reads it without touching ClickHouse.
 */
@Service
public class MetricKindRegistry {

	private final MetricKindRepository repository;

	public MetricKindRegistry(MetricKindRepository repository) {
		this.repository = repository;
	}

	/**
	 * Registers the kinds of metrics that have none yet and returns the registered kind of every one. The first
	 * writer of a name wins, also when two batches race, so the returned kind is the same for every caller.
	 *
	 * @param projectId the project
	 * @param proposed  the kind each metric name was reported as
	 * @return the registered kind of each name; absent for a project that no longer exists
	 */
	public Map<String, MetricKind> establish(UUID projectId, Map<String, MetricKind> proposed) {
		proposed.forEach((metric, kind) -> repository.establish(projectId, metric, kind.wireName()));
		return kindsOf(projectId, proposed.keySet());
	}

	/**
	 * Removes metrics from the registry once their data is gone, so they can be reported again as another kind.
	 *
	 * @param projectId the project
	 * @param metrics   the deleted metric names
	 */
	public void forget(UUID projectId, Collection<String> metrics) {
		repository.forget(projectId, metrics);
	}

	/**
	 * Reads the kinds of several metrics in one statement.
	 *
	 * @param projectId the authorised project
	 * @param metrics   the metric names
	 * @return the kind of each name the project has series of; the others are absent
	 */
	public Map<String, MetricKind> kindsOf(UUID projectId, Collection<String> metrics) {
		Map<String, MetricKind> kinds = new HashMap<>();
		for (MetricKindRow row : repository.findAllOf(projectId, metrics)) {
			kinds.put(row.getId().metric(), MetricKind.fromWireName(row.getKind()));
		}
		return kinds;
	}
}
