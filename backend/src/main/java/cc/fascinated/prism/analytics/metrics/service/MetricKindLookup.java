package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.query.service.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Reads the kind of a metric, which a query needs to tell which aggregations the metric supports. The caller has
 * already checked access to the project.
 */
@Component
public class MetricKindLookup {

	private final QueryRunner queryRunner;

	public MetricKindLookup(QueryRunner queryRunner) {
		this.queryRunner = queryRunner;
	}

	/**
	 * Finds the kind of a metric.
	 *
	 * @param projectId the authorised project
	 * @param metric    the metric name
	 * @return the kind, or {@code null} when the project has no series of that name
	 */
	public MetricKind find(UUID projectId, String metric) {
		List<ClickHouseRow> rows = queryRunner.run("SELECT toString(any(kind)) AS kind FROM metric_series "
			+ "WHERE project_id = {projectId:UUID} AND metric = {metric:String} HAVING count() > 0",
			Map.of("projectId", projectId.toString(), "metric", metric), Map.of());
		return rows.isEmpty() ? null : MetricKind.fromWireName(rows.getFirst().getString("kind"));
	}
}
