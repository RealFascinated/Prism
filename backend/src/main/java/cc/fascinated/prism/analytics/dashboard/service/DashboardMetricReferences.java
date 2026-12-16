package cc.fascinated.prism.analytics.dashboard.service;

import cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Finds the metrics a project's dashboards read. A panel names its metric in {@code query.metric}; the entries of
 * {@code query.metrics} only name result columns, so they never reference a metric.
 */
@Component
public class DashboardMetricReferences {

	private final DashboardRepository dashboardRepository;
	private final JsonMapper jsonMapper;

	public DashboardMetricReferences(DashboardRepository dashboardRepository, JsonMapper jsonMapper) {
		this.dashboardRepository = dashboardRepository;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Collects the metric names used by any panel of any dashboard of the project.
	 *
	 * @param projectId the project
	 * @return the referenced metric names
	 */
	public Set<String> referencedMetrics(UUID projectId) {
		Set<String> metrics = new HashSet<>();
		for (String definition : dashboardRepository.findDefinitionsOfProject(projectId)) {
			for (JsonNode panel : jsonMapper.readTree(definition).path("panels")) {
				JsonNode metric = panel.path("query").path("metric");
				if (metric.isString()) {
					metrics.add(metric.asString());
				}
			}
		}
		return metrics;
	}
}
