package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.metrics.model.MetricKindRow;
import cc.fascinated.prism.analytics.metrics.repository.MetricKindRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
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
	 * Finds the kind of a metric.
	 *
	 * @param projectId the authorised project
	 * @param metric    the metric name
	 * @return the kind, or {@code null} when the project has no series of that name
	 */
	public MetricKind find(UUID projectId, String metric) {
		return kindsOf(projectId, List.of(metric)).get(metric);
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

	private Map<String, MetricKind> kindsOf(UUID projectId, Collection<String> metrics) {
		Map<String, MetricKind> kinds = new HashMap<>();
		for (MetricKindRow row : repository.findAllOf(projectId, metrics)) {
			kinds.put(row.getId().metric(), MetricKind.fromWireName(row.getKind()));
		}
		return kinds;
	}
}
