package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.metrics.model.MetricKindId;
import cc.fascinated.prism.analytics.metrics.repository.MetricKindRepository;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Registers the kind of every metric that was stored before the registry existed, from its series in ClickHouse. It
 * runs once all beans exist but before the web server starts, so no request reads a metric without its kind. Metrics
 * that are registered already are left alone, so running it again changes nothing. A metric whose series disagree on
 * the kind is registered with one of them and logged, because queries read the metric as a single kind.
 */
@Component
public class MetricKindBackfill implements SmartInitializingSingleton {

	private static final Logger LOGGER = LoggerFactory.getLogger(MetricKindBackfill.class);
	private static final String KIND_SEPARATOR = ",";

	private final QueryRunner queryRunner;
	private final MetricKindRepository repository;
	private final MetricKindRegistry registry;

	public MetricKindBackfill(QueryRunner queryRunner, MetricKindRepository repository, MetricKindRegistry registry) {
		this.queryRunner = queryRunner;
		this.repository = repository;
		this.registry = registry;
	}

	@Override
	public void afterSingletonsInstantiated() {
		Set<MetricKindId> registered = new HashSet<>();
		repository.findAll().forEach((row) -> registered.add(row.getId()));
		for (ClickHouseRow row : queryRunner.run("SELECT toString(project_id) AS project, metric, "
			+ "arrayStringConcat(groupUniqArray(toString(kind)), '" + KIND_SEPARATOR + "') AS kinds "
			+ "FROM metric_series GROUP BY project_id, metric", Map.of(), Map.of())) {
			UUID projectId = UUID.fromString(row.getString("project"));
			String metric = row.getString("metric");
			if (registered.contains(new MetricKindId(projectId, metric))) {
				continue;
			}
			String[] kinds = row.getString("kinds").split(KIND_SEPARATOR);
			if (kinds.length > 1) {
				LOGGER.warn("Metric {} of project {} has series of several kinds ({}); registering {}", metric, projectId,
					String.join(", ", kinds), kinds[0]);
			}
			registry.establish(projectId, Map.of(metric, MetricKind.fromWireName(kinds[0])));
		}
	}
}
